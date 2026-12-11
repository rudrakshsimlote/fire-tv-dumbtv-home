# dumbtv home, extended

A privacy-first, ad-free home screen for a 2018 Fire TV Stick 4K (1st gen) that
Amazon has otherwise stopped meaningfully updating — built on top of
[humblemuzzu/dumbtv](https://github.com/humblemuzzu/dumbtv), extended with a
full visual redesign, a drawing board and an AI assistant backed by a
Cloudflare Worker, and a notification system, all running natively on
Android 7.1 (API 25).

![Home screen](docs-screenshots/home-screen.jpg)

## Why this exists

Fire OS bundles the stick with ads on the home screen, a recommendations rail
built from your own watch history, and background telemetry services that
exist purely to feed that. None of it is necessary to watch five apps. This
project replaces Amazon's home screen entirely — not by rooting the device,
but by winning the normal Android "who is the launcher" contest, the same way
any third-party launcher does, plus a watchdog that keeps winning it.

## The actual hard part: staying the launcher

Android 7.1's accessibility API refuses third-party services on this exact
Fire OS build, which is how most launcher-replacement tricks on other Fire TV
versions work. Instead, `Keeper` (a foreground service) reads the current
foreground package from `UsageStats` and calls `moveTaskToFront` the moment
Amazon's own launcher activity surfaces — not a real activity launch, so it
skips Android's 5-second app-switch cooldown that would otherwise make the
takeover visibly stutter.

Fire OS also updates occasionally in ways that can interfere with this. The
notification system below includes a watchdog: if several consecutive
takeover attempts fail in a row, it surfaces a notice offering to open
Android's own "choose Home app" screen directly, rather than silently losing
the fight.

## What it actually looks like

- **Real backgrounds, not a photo API** — 24 openly-licensed nature photos
  (Wikimedia Commons, full credits below), picked for the actual time of day,
  with a slow Ken Burns drift, water-glint sparkles placed only where a
  photo's own water is, and drifting mist
- **The screen's own light reacts to what you're looking at** — the focused
  app's dominant color (sampled from its own banner art) tints a soft glow
  rising behind the tile row and that tile's own focus ring
- **A hand-drawn icon for the one app with a bad banner** — StbEmu Pro ships
  a plain placeholder graphic, so it gets a custom glass-style icon baked
  once into a bitmap instead (teal-to-blue, baked offline specifically
  because this Android version doesn't hardware-accelerate soft blur during
  live drawing)

  ![StbEmu Pro's custom icon](docs-screenshots/stbemu-icon.jpg)

- **Header buttons that widen into labelled pills on focus**

  ![Header buttons](docs-screenshots/header-buttons.jpg)

- **A Diwali screensaver** with two hand-drawn, independently-flickering
  diyas, rising embers and a gold shimmer sweep across the caption text, the
  family's own photo behind it (not included in this repo for obvious
  reasons — see `install.sh`)
- **A real launch transition** — the tapped tile zooms slightly while
  everything else fades to black, timed to finish right as the app's own
  cold-start black screen would appear anyway, so it never feels like it
  added a wait

## Two extensions, backed by a Cloudflare Worker

Two more tiles, both native Android screens (not a WebView — this Android
version's browser engine is too old and too heavy for this to be worth doing
any other way):

- **A shared drawing board** — a phone page (plain HTML canvas, no
  framework) posts a snapshot to a Cloudflare Worker; the TV polls for it and
  shows it full-screen within a couple of seconds
- **A free AI assistant** — typed questions go to the same Worker, which
  calls Cloudflare Workers AI (a genuinely free tier, no third-party API key
  needed) and returns an answer, tuned to give real movie/show picks with a
  one-line reason each

  ![Assistant answering a movie question](docs-screenshots/assistant.jpg)

See [`worker/README.md`](worker/README.md) for deploying your own.

## Notifications

One reusable glass-pill component, not tied to any single feature:

![Drawing-received notification](docs-screenshots/notification.jpg)

- Someone sent a drawing
- The Home-screen takeover watchdog described above
- Remote battery running low (best-effort — there's no stable public API for
  this on Android 7.1; it calls a method real remote firmware responds to
  that Android only documented starting years later)
- Storage getting full

Reachable by the remote without ever stealing focus mid-navigation: Down from
a header button or Up from a tile reaches it if one is showing; ignoring it
just lets it fade out on its own.

## What's deliberately *not* here

- `screensaver.jpg` (a real family photo) and the real `home.conf` (real home
  coordinates) — see `.gitignore`; `home.conf.example` has placeholders
- The Cloudflare account token used to build the Worker — never written to
  any file in this project, verified before this repo's first push
- A root shell, an accessibility service that Fire OS would refuse anyway,
  and anything that calls home to this project's own author

## Debloat

Before any of the above, ~30 Amazon telemetry, ad-delivery and shopping
packages were disabled (`pm disable-user`, fully reversible, nothing
uninstalled) using
[itsmeterrylin/fire-tv-cleanup](https://github.com/itsmeterrylin/fire-tv-cleanup)
as a starting list, verified package-by-package against what was actually
running on this specific device rather than applied blind.

## Stack

Plain Android views (no Compose, no third-party UI library — this device's
RAM made that the right call), hand-rolled D-pad focus navigation, Canvas-
drawn icons and animations throughout, a Cloudflare Worker (vanilla JS, no
framework) with Workers AI and KV, and a plain static HTML/CSS/JS page for
the phone side of the drawing board.

## Building it

```
cd launcher
./build.sh            # outputs build/dumbtv-home.apk
adb install -r build/dumbtv-home.apk
adb push ../nature-photos /sdcard/Android/data/tv.dumbtv.home/files/nature
cp home.conf.example home.conf   # then edit weather.lat/lon and apps.order for your setup
adb push home.conf /sdcard/Android/data/tv.dumbtv.home/files/home.conf
```

Making it the actual Home app, on a non-rooted Fire OS 6 device, additionally
needs:

```
adb shell appops set tv.dumbtv.home GET_USAGE_STATS allow
```

then selecting it as Home the normal Android way (press Home, pick it, "always").

Notes sent from the phone page show as a big banner (or, for urgent ones, a
full-screen takeover with a chime) over whatever is playing. That needs
"draw over other apps", which Fire OS has no settings screen for:

```
adb shell appops set tv.dumbtv.home SYSTEM_ALERT_WINDOW allow
```

Without it, notes fall back to a small pill on the home screen and a toast
elsewhere.

## Credits

- [humblemuzzu/dumbtv](https://github.com/humblemuzzu/dumbtv) — the base
  launcher this is forked from (MIT)
- [itsmeterrylin/fire-tv-cleanup](https://github.com/itsmeterrylin/fire-tv-cleanup) —
  starting point for the debloat package list
- [Open-Meteo](https://open-meteo.com) — weather, no API key
- Fraunces, SIL Open Font License 1.1 — staged for a future serif clock
  treatment, not yet wired in
- Every photographer credited in [`nature-photos/credits.txt`](nature-photos/credits.txt)
