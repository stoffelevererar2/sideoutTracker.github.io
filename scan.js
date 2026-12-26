// The camera side of "Scan watch": shows the back camera in a <video> and
// reads QR codes from the middle of the picture. iPhones give web pages no QR
// reader of their own, so this uses jsQR (vendor/jsQR.js), loaded the first
// time the scanner is opened.

// The picture is shown enlarged, so that the small code on a watch looks big
// enough at the distance where the camera can still focus (about a hand's
// width). Keep in step with ".scan-frame video" in app.css.
const ZOOM = 2;
// What is on screen is what is read: the middle of the picture.
const CROP = 1 / ZOOM;
// The square is shrunk to at most this many pixels a side before reading:
// more only makes each read slower.
const MAX_SIDE = 1100;
const GAP_MS = 50;

let loading = null;

function loadReader() {
  if (typeof globalThis.jsQR === 'function') return Promise.resolve(globalThis.jsQR);
  loading ??= new Promise((resolve, reject) => {
    const s = document.createElement('script');
    s.src = 'vendor/jsQR.js';
    s.onload = () => (typeof globalThis.jsQR === 'function' ? resolve(globalThis.jsQR) : reject(new Error('reader')));
    s.onerror = () => reject(new Error('reader'));
    document.head.append(s);
  }).catch((err) => {
    loading = null;
    throw Object.assign(err, { name: 'ReaderError' });
  });
  return loading;
}

// Starts the camera in the given <video> and calls onText with the text of
// every QR code it reads, many times a second while one is in view. Resolves
// to { stop } once the camera runs; rejects when it cannot be started.
export async function startScanner(video, onText) {
  const jsQR = await loadReader();
  if (!navigator.mediaDevices || !navigator.mediaDevices.getUserMedia) {
    throw Object.assign(new Error('no camera here'), { name: 'NotSupportedError' });
  }
  const stream = await navigator.mediaDevices.getUserMedia({
    audio: false,
    // The sharpest picture the camera offers: the squares of the code are small.
    video: { facingMode: { ideal: 'environment' }, width: { ideal: 3840 }, height: { ideal: 2160 } },
  });
  video.srcObject = stream;
  video.play().catch(() => {});

  const canvas = document.createElement('canvas');
  const ctx = canvas.getContext('2d', { willReadFrequently: true });
  let stopped = false;
  let timer = 0;

  const tick = () => {
    if (stopped) return;
    const w = video.videoWidth;
    const h = video.videoHeight;
    if (w && h) {
      const side = Math.round(Math.min(w, h) * CROP);
      const out = Math.min(side, MAX_SIDE);
      if (canvas.width !== out) canvas.width = canvas.height = out;
      ctx.drawImage(video, (w - side) / 2, (h - side) / 2, side, side, 0, 0, out, out);
      const hit = jsQR(ctx.getImageData(0, 0, out, out).data, out, out, { inversionAttempts: 'dontInvert' });
      if (hit && hit.data && !stopped) onText(hit.data);
    }
    if (!stopped) timer = setTimeout(tick, GAP_MS);
  };
  tick();

  return {
    stop() {
      stopped = true;
      clearTimeout(timer);
      for (const track of stream.getTracks()) track.stop();
      video.srcObject = null;
    },
  };
}
