// Moves a finished match from the watch to the phone as text short enough for
// QR codes. No screen code in here. The watch writes the same format in Kotlin
// (watch/app/src/main/java/app/sideout/core/Transfer.kt): a change to one has
// to be made in the other.
//
// A match is packed into bytes:
//   0      format version, 1
//   1      flags: bit 0 the match asked who received, bit 1 it has a finish time
//   2..7   start time, milliseconds since 1970, big-endian
//   8..12  rules: bestOf, setPoints, deciderPoints, switchEvery, deciderSwitchEvery
//   then   if it has a finish time: seconds from start to finish, as a varint
//   then   the events:
//            0x00  the set was ended by hand
//            0x01  our server was swapped
//            0x10 + 2 * (they serve first) + (our first server)     a set starts
//            0x80 + 0x40 * (they won) + 0x10 * receiver + how       a rally, followed by
//                  a varint: seconds since the rally before it (since the start for the first)
//          receiver is 0 not recorded, 1 me, 2 partner. how is an index into HOW_CODES.
//
// The bytes are cut into parts, and each part travels as one QR code holding
//   "SO1:" + Base45 of [checksum of all the bytes, 2 bytes][part number][part count][this part's bytes]
// Base45 (RFC 9285) uses only characters a QR code stores compactly.

export const HOW_CODES = Object.freeze([
  'UNKNOWN',
  'ACE', 'BLOCK', 'DEFENSE', 'THEIR_ERROR',
  'THEIR_KILL', 'SERVE_ERROR', 'TRANSITION_ERROR',
  'KILL', 'THEIR_SERVE_ERROR', 'RALLY_WIN',
  'ACED', 'BLOCKED', 'ATTACK_ERROR', 'THEIR_DEFENSE',
]);

export const PREFIX = 'SO1:';
export const FORMAT = 1;
// The most bytes of a match in one part. With the prefix and the part header
// this fills a QR code of version 5 (37 squares a side): on a watch that makes
// each square about half a millimetre, which a phone camera can still tell apart.
export const MAX_CHUNK = 96;
const MAX_PARTS = 64;
const HEADER = 13;

const B45 = '0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ $%*+-./:';

export function base45Encode(bytes) {
  let out = '';
  for (let i = 0; i < bytes.length; i += 2) {
    if (i + 1 < bytes.length) {
      const n = bytes[i] * 256 + bytes[i + 1];
      out += B45[n % 45] + B45[Math.floor(n / 45) % 45] + B45[Math.floor(n / 2025)];
    } else {
      out += B45[bytes[i] % 45] + B45[Math.floor(bytes[i] / 45)];
    }
  }
  return out;
}

// Returns null for text that is not Base45.
export function base45Decode(text) {
  if (text.length % 3 === 1) return null;
  const out = [];
  for (let i = 0; i < text.length; i += 3) {
    const c = B45.indexOf(text[i]);
    const d = B45.indexOf(text[i + 1]);
    if (c < 0 || d < 0) return null;
    if (i + 2 < text.length) {
      const e = B45.indexOf(text[i + 2]);
      const n = c + d * 45 + e * 2025;
      if (e < 0 || n > 0xffff) return null;
      out.push(n >> 8, n & 0xff);
    } else {
      const n = c + d * 45;
      if (n > 0xff) return null;
      out.push(n);
    }
  }
  return Uint8Array.from(out);
}

// CRC-16/CCITT-FALSE.
export function crc16(bytes) {
  let crc = 0xffff;
  for (const b of bytes) {
    crc ^= b << 8;
    for (let i = 0; i < 8; i++) crc = crc & 0x8000 ? ((crc << 1) ^ 0x1021) & 0xffff : (crc << 1) & 0xffff;
  }
  return crc;
}

function pushVarint(out, n) {
  let v = Math.max(0, Math.floor(n));
  while (v >= 0x80) {
    out.push((v % 0x80) | 0x80);
    v = Math.floor(v / 0x80);
  }
  out.push(v);
}

const byte = (v, fallback) => (Number.isFinite(v) && v >= 0 && v <= 255 ? Math.round(v) : fallback);

// Packs a match record (the JSON shape both apps store) into bytes.
export function packMatch(m) {
  const out = [];
  const startedAt = Number.isFinite(m.startedAt) ? Math.max(0, Math.round(m.startedAt)) : 0;
  const finished = Number.isFinite(m.finishedAt);
  out.push(FORMAT, (m.askReceiver === true ? 1 : 0) | (finished ? 2 : 0));
  for (let i = 5; i >= 0; i--) out.push(Math.floor(startedAt / 2 ** (8 * i)) % 256);
  const r = m.rules || {};
  out.push(byte(r.bestOf, 3), byte(r.setPoints, 21), byte(r.deciderPoints, 15), byte(r.switchEvery, 7), byte(r.deciderSwitchEvery, 5));
  if (finished) pushVarint(out, Math.round((m.finishedAt - startedAt) / 1000));

  let lastSec = 0;
  for (const e of m.events || []) {
    if (e.t === 'end') out.push(0x00);
    else if (e.t === 'swap') out.push(0x01);
    else if (e.t === 'set') out.push(0x10 | (e.first === 'them' ? 2 : 0) | (e.server === 1 ? 1 : 0));
    else if (e.t === 'rally') {
      const how = Math.max(0, HOW_CODES.indexOf(e.how));
      const rcv = e.rcv === 0 ? 1 : e.rcv === 1 ? 2 : 0;
      out.push(0x80 | (e.w === 'them' ? 0x40 : 0) | (rcv << 4) | how);
      const sec = Number.isFinite(e.at) ? Math.max(lastSec, Math.round((e.at - startedAt) / 1000)) : lastSec;
      pushVarint(out, sec - lastSec);
      lastSec = sec;
    }
  }
  return Uint8Array.from(out);
}

// Turns packed bytes back into a match record. Returns null when the bytes
// are not a match this version understands.
export function unpackMatch(bytes) {
  if (!bytes || bytes.length < HEADER || bytes[0] !== FORMAT) return null;
  let at = 2;
  let startedAt = 0;
  for (let i = 0; i < 6; i++) startedAt = startedAt * 256 + bytes[at++];
  const rules = {
    bestOf: bytes[at++],
    setPoints: bytes[at++],
    deciderPoints: bytes[at++],
    switchEvery: bytes[at++],
    deciderSwitchEvery: bytes[at++],
  };
  let ok = true;
  const varint = () => {
    let v = 0;
    let scale = 1;
    for (let i = 0; i < 6; i++) {
      if (at >= bytes.length) break;
      const b = bytes[at++];
      v += (b & 0x7f) * scale;
      if (b < 0x80) return v;
      scale *= 0x80;
    }
    ok = false;
    return 0;
  };
  const flags = bytes[1];
  const finishedAt = flags & 2 ? startedAt + varint() * 1000 : null;

  const events = [];
  let sec = 0;
  while (ok && at < bytes.length) {
    const b = bytes[at++];
    if (b === 0x00) events.push({ t: 'end' });
    else if (b === 0x01) events.push({ t: 'swap' });
    else if ((b & 0xfc) === 0x10) events.push({ t: 'set', first: b & 2 ? 'them' : 'us', server: b & 1 });
    else if (b & 0x80) {
      const how = HOW_CODES[b & 0x0f];
      const rcv = (b >> 4) & 3;
      sec += varint();
      if (!how || rcv === 3) ok = false;
      else {
        const e = { t: 'rally', w: b & 0x40 ? 'them' : 'us', how, at: startedAt + sec * 1000 };
        if (rcv) e.rcv = rcv - 1;
        events.push(e);
      }
    } else ok = false;
  }
  if (!ok) return null;
  return {
    v: 1,
    // The same match scanned twice gets the same id, so it replaces itself.
    id: `watch-${startedAt}`,
    startedAt,
    finishedAt,
    source: 'watch',
    askReceiver: (flags & 1) === 1,
    rules,
    events,
  };
}

// Cuts packed bytes into the texts of the QR codes, parts as equal as possible.
export function toParts(bytes, maxChunk = MAX_CHUNK) {
  const size = Math.max(1, Math.floor(maxChunk));
  const count = Math.max(1, Math.ceil(bytes.length / size));
  if (count > MAX_PARTS) throw new RangeError('too many parts');
  const each = Math.ceil(bytes.length / count);
  const crc = crc16(bytes);
  const parts = [];
  for (let i = 0; i < count; i++) {
    const chunk = bytes.subarray(i * each, Math.min(bytes.length, (i + 1) * each));
    parts.push(PREFIX + base45Encode(Uint8Array.from([crc >> 8, crc & 0xff, i, count, ...chunk])));
  }
  return parts;
}

// Collects the parts as the camera sees them, in any order and any number of
// times, and hands over the bytes once every part has been seen.
export class PartCollector {
  constructor() {
    this.reset();
  }

  reset() {
    this.key = -1;
    this.count = 0;
    this.parts = new Map();
  }

  get have() {
    return this.parts.size;
  }

  // Returns { ok: false } for a code that is not ours, otherwise
  // { ok: true, fresh, have, count, bytes }: fresh says the part was new, and
  // bytes holds the whole match once all parts are in (null until then).
  add(text) {
    if (typeof text !== 'string' || !text.startsWith(PREFIX)) return { ok: false };
    const raw = base45Decode(text.slice(PREFIX.length));
    if (!raw || raw.length < 5) return { ok: false };
    const key = (raw[0] << 8) | raw[1];
    const index = raw[2];
    const count = raw[3];
    if (count < 1 || count > MAX_PARTS || index >= count) return { ok: false };
    // A different match, or the same one cut differently: start over.
    if (key !== this.key || count !== this.count) {
      this.reset();
      this.key = key;
      this.count = count;
    }
    const fresh = !this.parts.has(index);
    if (fresh) this.parts.set(index, raw.subarray(4));
    let bytes = null;
    if (this.parts.size === count) {
      const all = [];
      for (let i = 0; i < count; i++) all.push(...this.parts.get(i));
      bytes = Uint8Array.from(all);
      if (crc16(bytes) !== key) {
        this.reset();
        return { ok: false };
      }
    }
    return { ok: true, fresh, have: this.parts.size, count, bytes };
  }
}
