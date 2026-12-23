# Sideout

A beach volleyball tracker. Two taps per rally: who won, then how. From that it
works out sideout %, points won on serve and how they were won, numbers per
server, long rallies and how the match flowed.

Live at https://stoffelevererar2.github.io/sideoutTracker.github.io/

On an iPhone: open the address in Safari, then Share → Add to Home Screen. It
runs offline after the first visit and keeps every match on the phone.

## What is where

| Path | What it is |
|---|---|
| `index.html`, `app.js`, `app.css` | The screens: start page, tracking, stats |
| `core.js` | The rules and the stats, with no screen code in it |
| `sw.js`, `manifest.webmanifest`, `icon-*.png` | Offline start and the home-screen icon |
| `test/` | Tests for `core.js` |
| `watch/` | The same rules in Kotlin, for a Wear OS watch app that is not built yet |
| `tools/make_icons.py` | Redraws the icons: `python tools/make_icons.py .` |
| `dev-server.mjs` | Serves the app on this computer for trying it out |

The rules exist twice, in `core.js` and in `watch/app/src/main/java/app/sideout/core`.
A change to one has to be made in the other.

## Working on it

Needs Node 22 or later. Nothing to install.

```
npm test             # run the tests
node dev-server.mjs  # then open http://localhost:8765
```

## Publishing

GitHub Pages serves the `main` branch from the repository root, so a push to
`main` is a release. `_config.yml` keeps everything except the app's own files
out of the published site.

When a file of the app changes, raise the cache name in `sw.js` (`sideout-v1`,
`sideout-v2`, …) so phones drop their stored copy of the old version.
