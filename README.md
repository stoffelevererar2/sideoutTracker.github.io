# Sideout

A beach volleyball tracker. Two taps per rally: who won, then how. From that it
works out sideout %, points won on serve and how they were won, numbers per
server, long rallies and how the match flowed.

Sideout per player is optional and costs no extra tap. With it on, the
screen shows four fields while the other team serves: the column is who won
the rally, the row is which of us received. It can be switched on and off when
a match is started and from the menu during a match. A rally then carries
`rcv` (0 me, 1 partner) and the match carries `askReceiver`. A serve of theirs
that never came over counts for neither player.

Live at https://stoffelevererar2.github.io/sideoutTracker.github.io/

On an iPhone: open the address in Safari, then Share → Add to Home Screen. It
runs offline after the first visit and keeps every match on the phone.

## What is where

| Path | What it is |
|---|---|
| `index.html`, `app.js`, `app.css` | The screens: start page, tracking, stats |
| `core.js` | The rules and the stats, with no screen code in it |
| `transfer.js` | The compact form of a match that travels from the watch as QR codes |
| `scan.js`, `vendor/jsQR.js` | The camera screen that reads those codes; jsQR is the QR reader (Apache 2.0) |
| `sw.js`, `manifest.webmanifest`, `icon-*.png` | Offline start and the home-screen icon |
| `test/` | Tests for `core.js` and `transfer.js` |
| `watch/` | The Wear OS watch app (Kotlin), with its own copy of the rules |
| `tools/make_icons.py` | Redraws the icons: `python tools/make_icons.py .` |
| `dev-server.mjs` | Serves the app on this computer for trying it out |

The rules exist twice, in `core.js` and in `watch/app/src/main/java/app/sideout/core`.
A change to one has to be made in the other. The same goes for the transfer
format: `transfer.js` here and `Transfer.kt` there. Both test suites check the
same sample match against the same expected texts.

## Working on it

Needs Node 22 or later. Nothing to install: the one outside library, jsQR, is
a single file kept in `vendor/`.

```
npm test             # run the tests
node dev-server.mjs  # then open http://localhost:8765
```

## The watch app

`watch/` is a Wear OS app for round watches such as the Galaxy Watch 4. It
tracks with the same two taps, keeps the screen on during a match, buzzes on
side switches and set ends, and stores every match on the watch in the same
format the phone app uses.

| Path under `watch/app/src/main/java/app/sideout/` | What it is |
|---|---|
| `core/` | The rules, the stats, the storage format, the transfer format and the QR code maker, with no screen code |
| `data/MatchStore.kt` | The match in progress and the saved matches, as files on the watch |
| `ui/` | The screens: start page, tracking, menu, stats, and the codes for the phone |
| `Buzzer.kt` | The vibration patterns |

Needs JDK 17 or later and the Android SDK (platform 37.2 and build tools 36),
with `ANDROID_HOME` pointing at the SDK.

```
cd watch
./gradlew :app:testDebugUnitTest   # tests for the rules, the format and the storage
./gradlew :app:assembleDebug       # builds app/build/outputs/apk/debug/app-debug.apk
```

To put it on a watch, switch on wireless debugging on the watch, then:

```
adb pair <address the watch shows>      # once, with the code the watch shows
adb connect <address the watch shows>
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Not there yet: heart rate, and timing how long each rally lasted.

## From the watch to the phone

The watch has no connection to an iPhone, so a match travels as a picture.

1. On the watch, open a saved match and tap **Send to phone**. The watch shows
   the match as a QR code. A long match is two or more codes shown in turn,
   one second each.
2. On the phone, open Sideout and tap **Scan watch**. Hold the watch a hand's
   width from the camera until every code has been read. The match is saved
   with the phone's other matches and opens on its stats page.

If the phone does not read the code, tap the code on the watch: the match is
cut into more codes with bigger squares. Scanning the same match again
replaces it, it is never saved twice.

Nothing leaves the two devices. The layout of the bytes is written out at the
top of `transfer.js`: about two bytes a rally, cut into parts of at most 96
bytes, each sent as `SO1:` followed by Base45 text. The watch draws the codes
with its own small QR maker (`core/Qr.kt`), so the watch app has no outside
library.

Use Sideout from the home screen on the iPhone, not from a Safari tab: the two
keep separate copies of the saved matches, and Safari can clear a tab's copy
after a week without a visit.

## Publishing

GitHub Pages serves the `main` branch from the repository root, so a push to
`main` is a release. `_config.yml` keeps everything except the app's own files
out of the published site.

When a file of the app changes, raise the cache name in `sw.js` (`sideout-v1`,
`sideout-v2`, …) so phones drop their stored copy of the old version.
