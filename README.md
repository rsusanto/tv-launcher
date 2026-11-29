# TV Launcher

A calm, lightweight home screen for Android TV: five apps, today's weather, a clock, and a wallpaper that changes
by itself. Everything works with the remote's D-pad, and it runs smoothly on cheap TVs with about 1 GB of RAM.

![TV Launcher home screen](docs/screenshot.png)

> **Fully vibe-coded.** Every line here, from the Android app to the data scripts, these docs included, was
> written by an AI coding assistant (Claude Code) from plain-language requests and feedback, and checked on real
> TVs. No human wrote the code by hand.

## Features

- **Five pinned apps** in one row. Apps with a TV banner show it; the rest show their icon on a matching colour.
- **Weather** for where the TV is, or a city you pick: today's low and high, the day's worst weather (so a
  thunderstorm this afternoon shows in the morning), and sunrise and sunset times, from
  [Open-Meteo](https://open-meteo.com) (free, no key). With no location and no city yet, it asks you to choose one.
- **Clock and date**, plus Wi-Fi or Ethernet status.
- **Wallpaper**, chosen under Settings → Change wallpaper:
  - **Default**: a drawn dusk lake. It works offline.
  - **The solar system**: about 90 hand-picked NASA photos of the planets, their moons, our Moon, comets,
    the Sun, and aurora and airglow seen from orbit, each with a short line about what it shows.
  - **Places around the world**: Bing's daily photos.
  - **Films**: backdrops from family-friendly films (G/PG, plus a hand-picked list such as Star Wars and
    Harry Potter), safe for young kids.

  Live sets change slide every minute, with a short caption, and show six new pictures each day from local
  midnight. Nothing depends on a server of ours: the pictures' list lives in this repo (see Developing).
- **All apps** screen to open anything installed and choose which five are pinned.
- **Check for updates** in the settings menu: installs the newest GitHub release over the old one (Android
  asks you to confirm, and the first time to allow TV Launcher to install apps).
- Small: about 240 KB, no Google Play services and no tracking.

Needs Android 5.0 or newer. Tested on Android 11 TVs.

## Install

1. Download `TvLauncher.apk` from the latest [Release](../../releases/latest).
2. Copy it to the TV and open it, or run `adb install TvLauncher.apk`.
3. Press **Home** on the remote and choose **TV Launcher → Always**.

Google TV devices don't offer that choice. There it opens as a normal app, or it can be made the home screen
over adb by disabling the stock launcher.

To go back, open Android TV settings → Apps → TV Launcher → Clear defaults, or just uninstall it.

## Using it

| Where | Press | What happens |
| --- | --- | --- |
| An app on the home row | OK | Opens it. An empty slot opens All apps. |
| An app on the home row | Hold OK | Move left or right, unpin, or app info |
| Weather | OK | Use this TV's location, or type a city |
| Gear button (or the remote's Menu key) | OK | All apps · Change wallpaper · Android TV settings · Check for updates |
| An app in All apps | OK | Opens it |
| An app in All apps | Hold OK | Pins or unpins it (up to five) |

Left and right wrap around within a row. Up and down move between the top bar and the apps.

On first start it pins the first five it finds of: YouTube, Prime Video, Disney+, Jellyfin, Netflix, Spotify,
YouTube Kids, VLC.

## Developing

There's no Gradle and no Android Studio project. `build.sh` calls the SDK tools directly, so a build takes a few
seconds. The app is plain Java 8 (lambdas included) with no libraries, and the whole UI is built in code.

### Build

It needs a JDK (17 or newer), `zip`, and two pieces of Google's Android SDK: build-tools 35.0.0 and the android-35
platform. With Android's command-line tools (`sdkmanager`, from
[developer.android.com/studio](https://developer.android.com/studio#command-line-tools-only)):

```bash
sdkmanager --sdk_root=$HOME/Android "build-tools;35.0.0" "platforms;android-35"   # asks you to accept the SDK license
./build.sh
adb install -r TvLauncher.apk
```

- **Where build.sh finds the SDK:** in `$ANDROID_HOME`, then `~/Android`. `BUILD_TOOLS` (a build-tools directory) and
  `ANDROID_JAR` override either. GitHub's Ubuntu runners already have both, so CI installs nothing.
- **Signing:** the APK is signed with `tvlauncher.keystore` (alias `tvlauncher`, password from
  `KEYSTORE_PASSWORD`, default `android`). The keystore isn't in the repo. Without it the script makes a new one,
  and Android only installs an update over a build signed with the same key.
- **Versions:** they come from git. versionCode is the manifest's versionCode (200) + the commit count, and versionName is `<base>.<commit count - 1>` (the first commit is 1.1.0), with `-dev`
  added when there are uncommitted changes. Commits that only touch `data/` don't count.
- **Tests:** `tests/` holds plain-Java tests of the app's logic (version compare, the daily slide pick, weather codes,
  the two letters on an icon-less tile).
  `build.sh` runs them on every build, locally and in CI; a failure stops the build.
- **Releases:** CI (`.github/workflows/build.yml`) builds every push to `main` (except data-only ones) and
  publishes a Release. It needs the `KEYSTORE_BASE64` and `KEYSTORE_PASSWORD` secrets.

### Rules worth knowing

- **Sizes:** the layout is designed on a 1920 × 1080 grid. Always size things with `Ui.px()` / `Ui.fpx()`, never dp.
- **D-pad only:** every control must be a real focusable view, and its focused look is its "selected" state.
- **Keep it light:** no continuous animation on the home screen. A slow wallpaper drift once kept a whole CPU
  core busy. Slides are still images with a one-second cross-fade. After a change, install it on a TV and run
  `tools/perf.sh <tv ip>`: it measures idle CPU, memory and frame times and compares them with that TV's last run.
- **Text:** every piece of UI text is a string in `res/values/strings.xml`, never a literal in Java.
- **Kid-safe content:** the films set must stay safe for young children. Battles and monsters are fine;
  revealing or suggestive content is not. Don't widen the film filters by rating alone. See
  `tools/ambient/build.mjs`. The solar-system list is checked picture by picture.

`CLAUDE.md` holds the full list of conventions; the AI assistant reads it, and so should you.

### Project layout

```
AndroidManifest.xml          package com.rsusanto.tvlauncher, HOME + LEANBACK_LAUNCHER
build.sh                     the whole build
src/com/rsusanto/tvlauncher/
  MainActivity   wires home together: the app list, pins, network, Back
  HomeRow        the five pinned tiles, the focused app's name, the hold-OK menu
  Header         weather, clock, network, settings menu
  Updater        Check for updates: the latest GitHub release, installed through Android's package installer
  AppDrawer      All apps screen and pinning
  AppTile        banner / icon / empty tile with focus ring and pin badge
  LiveWallpaper  the background: slides, or the Default landscape when there are none
  SlideArt       draws photo slides and the shading behind the text
  Ambient        fetches the chosen set's data, picks the day's slides, caches their images
  Wallpaper      the drawn dusk lake; Fades: top and bottom shading
  Weather        today's forecast from Open-Meteo; city lookup
  DeviceLocation the TV's location and its place name
  Net            plain HTTP GETs, and conditional ones (ETag)
  Ui             design scale, colours, fonts, shapes
tests/                       LogicTest: plain-Java checks of the app's logic, run by build.sh
res/values/strings.xml       all UI text
res/drawable/                line and weather icons (VectorDrawables), launcher icon, TV banner
assets/fonts/                Manrope (SIL OFL, see LICENSE-manrope.txt)
data/                        the wallpaper sets' data (space, places, films .json), refreshed daily
tools/ambient/               build.mjs, which makes data/; space.json, the hand-picked NASA photos
tools/perf.sh                performance check on a TV (CPU, memory, frame times); runs are kept in .perf/
```

### Wallpaper data

The app needs no server of its own. Weather comes straight from Open-Meteo. The live wallpaper reads
`data/space.json`, `data/places.json` and `data/films.json` from GitHub, in the repo the APK was built from
(`build.sh` writes the address in; set `DATA_BASE` to override it for testing). Each file is a pool of slides:

```json
{ "updated": "2026-11-29T09:30:00Z",
  "slides": [ { "kind": "space", "label": "JUPITER", "title": "The Great Red Spot",
                "text": "A storm bigger than Earth…", "meta": ["NASA · Voyager 2"],
                "image": "https://images-assets.nasa.gov/…~large.jpg", "whole": false } ] }
```

The TV picks six slides a day from the pool by its own date (places: the newest photo plus five), so slides
change at local midnight even offline. The images stay where they're published (NASA, Bing, TMDB); only the
small JSON files live here.

A GitHub Action (`.github/workflows/ambient.yml`) runs `tools/ambient/build.mjs` every day and commits
`data/` when it changed. Those commits don't build an APK or change the version.

**Fork it:** enable Actions in your fork, and the APK your fork builds reads your fork's `data/` and updates from your fork's Releases. For the films
set, add a TMDB key (free at themoviedb.org) as a secret: `gh secret set TMDB_API_KEY`. Without one, films are
skipped and the other sets still work. To add solar-system photos, add NASA image ids to
`tools/ambient/space.json` (set `"whole": true` for a planet or moon on black that shouldn't be cropped), then
run `node tools/ambient/build.mjs` (Node 24+, no dependencies).

### Credits

- Weather: [Open-Meteo](https://open-meteo.com) (data under CC BY 4.0).
- Solar system photos: NASA (public domain), and partners such as ESA where shown on the slide.
- Places: Bing's daily photos, © their photographers and agencies as credited on each slide. They're shown from
  Bing's own servers and aren't stored in this repo.
- Films: film data and backdrops from [TMDB](https://www.themoviedb.org). This product uses the TMDB API but is not
  endorsed or certified by TMDB.
- Font: Manrope (SIL Open Font License, see `LICENSE-manrope.txt`).

### Testing tips

Make the slideshow faster over adb (the setting is kept until cleared; the minimum is 3 s):

```bash
adb shell am start -n com.rsusanto.tvlauncher/.MainActivity --ei slide_seconds 5
adb shell am start -n com.rsusanto.tvlauncher/.MainActivity --ei slide_seconds 0   # back to 60 s
```

Take a screenshot:

```bash
adb shell screencap -p /sdcard/shot.png && adb pull /sdcard/shot.png && adb shell rm /sdcard/shot.png
```
