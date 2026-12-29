<div align="center">

<img src="android/play-store/feature-graphic-1024x500.png" alt="Roadbooker FIM — Self-Reliant GPX to Tulip Roadbook for Android & Android Auto" width="100%" />

# Roadbooker FIM

**Turn any GPX track into a live FIM rally roadbook, ICO tripmeter, and Android Auto cockpit — 100% on-device.**

[![Android Auto](https://img.shields.io/badge/Android%20Auto-NavigationTemplate-0055cc?logo=androidauto&logoColor=white)](#android-auto--rally-cockpit-on-your-head-unit)
[![Android API 36](https://img.shields.io/badge/Android-API%2026--36-2e7d32?logo=android&logoColor=white)](#build-android--android-auto-app)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.0%20%7C%20Compose-7f52ff?logo=kotlin&logoColor=white)](#how-it-works)
[![Python](https://img.shields.io/badge/Python-3.11%2B-3776ab?logo=python&logoColor=white)](#python-engine-web-simulator--a5-pdfsvg)
[![License: GPL-3.0](https://img.shields.io/badge/License-GPL--3.0-f57c00)](LICENSE)

*No subscription. No cloud server. No ads. Load a `.gpx`, fetch real OpenStreetMap junctions & landmarks once, cache offline, and ride.*

</div>

---

## Join the Beta / Android Auto Demo

Roadbooker FIM (`ch.pedretti.roadbooker`) is distributed via **Google Play Closed Testing** (`v0.2.3`, API 36) — installing from Play Store lets Android Auto recognize the app natively without Developer Mode or *Unknown Sources*.

1. **Join the tester Google Group** (using your Google Play account):
   https://groups.google.com/g/roadbooker-fim-testers (`roadbooker-fim-testers@googlegroups.com`)
2. **Opt in & install from Google Play:**
   - Web opt-in: https://play.google.com/apps/testing/ch.pedretti.roadbooker
   - Google Play Store: https://play.google.com/store/apps/details?id=ch.pedretti.roadbooker

*(Closed Testing `v0.2.3` is currently in Google Play review — joining the Google Group now grants automatic access as soon as review completes.)*

- **Feedback & compatibility reports:** [Open a GitHub Issue](https://github.com/stepedro83/roadbooker/issues/new?template=beta-access.md) or email [stefano.pedretti@gmail.com](mailto:stefano.pedretti@gmail.com?subject=Roadbooker%20FIM%20Beta%20Feedback).

---

## Android Auto — Rally Cockpit on Your Head Unit

Roadbooker ships as a native **`CarAppService`** (`NAVIGATION` category, `minCarApiLevel = 2`) rendering directly onto the Android Auto **`NavigationTemplate`** surface:

<p align="center">
  <img src="docs/images/android-auto-real.jpg" alt="Roadbooker FIM running live on an Android Auto head unit" width="100%" />
</p>

<details>
<summary><b>View 16:9 Android Auto cockpit layout diagram</b></summary>

<p align="center">
  <img src="docs/images/android-auto-cockpit.svg" alt="Roadbooker FIM Android Auto 16:9 cockpit mockup" width="100%" />
</p>

</details>

- **Rolling 3-row FIM roadbook** on the right with marginal badges, blue total-km bands, short-distance green highlights & `↓` arrows, real multi-branch junction tulips, danger `!!!` frames, and directional landmark pictograms.
- **Rally instrument cluster** on the left with `CAP` compass heading, blue **ICO ODO**, partial distance, live speed & elevation, active **`DZ`** speed-limit radar sign, and green **`WP OPEN`** repeater pill (distance + bearing to waypoint).
- **Glove-friendly Android Auto strips:**
  - Top `ActionStrip`: `▲` / `▼` manual tulip scroll · `Map` (toggles live OpenTopoMap/OSM/Satellite tiles right inside the cockpit) · `Menu` (`Route to Destination`, `Wheel Controls ON/OFF`, Day/Night theme, Stage switcher).
  - Bottom `MapActionStrip`: icon-only `-0,01` · `+0,01` · `SNAP` · `RST` ICO tripmeter calibration.
- **Native Play Store trust:** Distributed as `ch.pedretti.roadbooker` via Google Play Internal Testing (`v0.2.1`, API 36) so Android Auto recognizes and displays it cleanly without Developer Mode or *Unknown Sources*.
- **HUD & instrument cluster sync:** Pushes live turn-by-turn `Trip` / `Maneuver` updates through Android Auto's `NavigationManager` so windshield HUDs and digital clusters show the active tulip maneuver, CAP, and remaining distance.
- **Voice navigation (`ACTION_NAVIGATE`) & Live GPS only:** Say *"Hey Google, navigate to [destination] with Roadbooker"* — Android Auto hands the destination straight to Roadbooker (`CarContext.ACTION_NAVIGATE`), which generates the roadbook using your last routing profile. Android Auto runs purely on live GNSS (no `SIM` clutter) with **`Route to Destination`** (`SearchTemplate` + Valhalla/OSRM routing) and optional **Steering-Wheel Media Controls**.
- **Multi-language:** Full UI localization in **English, Italiano, Deutsch, Français, and Español** (`locales_config.xml`).

---

## Phone & Tablet — FIM Roadbook Tower & Trail Map

Mount your phone or tablet in landscape and Roadbooker switches to a **full-width FIM Roadbook Tower** — just like a physical rally scroll tower — with instant access to an interactive multi-layer trail map:

<p align="center">
  <img src="docs/images/phone-tower-and-map.svg" alt="Landscape FIM Roadbook Tower and Interactive OpenTopoMap Trail Map" width="100%" />
</p>

- **Landscape FIM Tower mode:** `148 dp` high-contrast tulip rows filling the screen (full active-note visibility with `BoxWithConstraints`), enlarged CAP/ODO header telemetry (`CAP`, blue `ODO`, `PART`, `km/h`, `DZ`, `WP OPEN`), and a slim bottom control strip.
- **Share from Google Maps & `geo:` links:** Tap **Share → Roadbooker FIM** on any Google Maps place, pin, or multi-stop itinerary — Roadbooker resolves `maps.app.goo.gl` / `goo.gl/maps`, unwraps EU `consent.google.*` redirects, extracts exact `!3d/!4d` coordinates and intermediate `/maps/dir/` waypoints, and builds the FIM roadbook immediately using your last profile. Also opens `geo:`, `google.navigation:`, OpenStreetMap, and Apple Maps links from WhatsApp, Calendar, or Browser.
- **On-device Auto-Routing:** Search destinations via Nominatim (or raw `lat, lon`) with 4 routing profiles (**Enduro / Dirt**, **Scenic Moto**, **Fast Road**, and offline **Direct CAP**). Your last chosen profile is persisted and reused automatically by Maps Share and Android Auto voice navigation.
- **OpenTopoMap / OSM / Satellite trail map:** Smooth Web Mercator slippy tiles with persistent disk caching, 2-finger pinch-to-zoom, pan/scroll, rider-follow (`◎`), stage fit (`Fit`), night-mode dimming, and surface-coded GPX track (`ROAD` blue, `TRACK` orange, `OFF-TRACK` dashed purple).
- **Direct `.gpx` open & share:** Tap a `.gpx` in Files, Gmail, WhatsApp, Telegram, or Drive — or use **Share → Roadbooker FIM**.
- **Keep screen always on:** Persistent `FLAG_KEEP_SCREEN_ON` toggle in **⚙ Settings** (enabled by default).
- **Self-reliant offline cache:** Overpass OSM roads, intersections, speed limits, and 24 landmark categories are cached permanently per track, with instant GPX-only fallback when offline.

### Steering-Wheel & Bluetooth Handlebar Controls

- **Car Steering-Wheel Media Controls** (toggle in **⚙ Settings** or Android Auto **Menu**, via `MediaSession`):
  - `Next` / `Prev`: scroll active note `±1` in `NOTE` mode, or adjust ODO `±0,01 km` in `ODO` mode.
  - `1× Play/Pause`: toggle `NOTE ↔ ODO` mode (with beep feedback).
  - `2× Play/Pause`: `SNAP` ODO to active tulip.
  - Hold `FF` / `RW`: adjust ODO `±0,10 km`.
- **Bluetooth Handlebar / HID Remotes** (DMD, BarButtons, Carpe Iter, F2R, keyboards, gamepads). Open **⚙ Settings** for a live **`Last key:`** tester.

| Action | Supported Keys |
| :--- | :--- |
| **Roll UP** (previous tulip) | `Vol +`, `D-Pad ↑`, `F1`, `W`, `PgUp`, `Button Y` |
| **Roll DOWN** (next tulip) | `Vol −`, `D-Pad ↓`, `F2`, `S`, `PgDn`, `Button A` |
| **ODO −0,01** *(hold: −0,10)* | `D-Pad ←`, `Prev Track`, `F3`, `A`, `−` |
| **ODO +0,01** *(hold: +0,10)* | `D-Pad →`, `Next Track`, `F4`, `D`, `+` / `=` |
| **SNAP ODO** *(long-press: RST)* | `Enter`, `D-Pad Center`, `Play/Pause`, `F5`, `C` |
| **RST Partial** | `R` *(or long-press SNAP)* |
| **Toggle Map** | `M`, `F6` |
| **Toggle Auto-scroll** | `Space`, `F7` |

*(Both `ACTION_DOWN` and `ACTION_UP` are consumed on mapped keys so Android's volume overlay does not block the roadbook.)*

---

## How It Works

```mermaid
flowchart LR
    GPX["GPX Track / Waypoints"] --> PARSE["GPX Parser<br/>(XML-safe, multi-stage)"]
    MAPS["Google Maps Share / geo:<br/>AA Voice ACTION_NAVIGATE"] --> LINK["MapLinkParser +<br/>Auto-Router (Valhalla · OSRM · CAP)"]
    LINK --> PARSE
    PARSE --> OSM["Overpass OSM Corridor<br/>(surface, junctions, speed, 24 landmarks)"]
    OSM --> CACHE[("Offline Disk Cache<br/>(GPX-only fallback)")]
    CACHE --> ANALYZE["Elastic Road Snapping &<br/>FIM Tulip Analyzer"]
    ANALYZE --> AA["Android Auto<br/>NavigationTemplate + HUD"]
    ANALYZE --> PHONE["Phone / Tablet<br/>FIM Tower + Topo Map"]
    ANALYZE --> WEB["Web Simulator<br/>(roadbooker-sim)"]
    ANALYZE --> SVG["Printable A5 SVGs<br/>(148×210 mm)"]
```

- **Pure Kotlin `:core`** powers Android & Android Auto independently of any server.
- **Python `roadbooker`** mirrors the same FIM pipeline for batch A5 SVG generation, JSON export, and the live browser evaluator.

---

## Build Android & Android Auto App

No local Android Studio or SDK required — [`android/build.sh`](android/build.sh) builds inside Docker (`roadbooker/android-sdk:36`, API 36):

```sh
./android/build.sh test     # Run pure-Kotlin :core unit tests
./android/build.sh debug    # Assemble debug APK
./android/build.sh release  # Build signed release AAB + APK (requires signing env vars)
```

For Google Play release setup (upload keystore, Play App Signing, Data Safety, and Android Auto checklist), see [`android/play-store/PLAY_RELEASE_CHECKLIST.md`](android/play-store/PLAY_RELEASE_CHECKLIST.md) and [`android/play-store/privacy-policy.md`](android/play-store/privacy-policy.md).

---

## Python Engine, Web Simulator & A5 SVG

### Install

```sh
python3 -m venv .venv
.venv/bin/pip install -e '.[dev]'
```

Optional OSM `osmapi` backend:

```sh
.venv/bin/pip install -e '.[osm]'
```

### Quick Start

```sh
# Render printable A5 portrait SVG pages (Overpass OSM enabled, offline fallback)
.venv/bin/roadbooker --gpx test/test1.gpx --out out/

# Offline / deterministic render
.venv/bin/roadbooker --gpx test/test1.gpx --out out/ --no-osm

# Export digital roadbook JSON (with synthetic FIM waypoints & DZ/FZ speed zone)
.venv/bin/roadbooker --gpx test/test1.gpx --out out/ --no-osm --format json --auto-rally-zones

# Launch the side-by-side live web simulator (real OSM terrain/map evaluator)
.venv/bin/roadbooker-sim --gpx test/test1.gpx
```

<details>
<summary><b>Preview generated A5 printable roadbook page (<code>test/golden/page-1.svg</code>)</b></summary>

<p align="center">
  <img src="test/golden/page-1.svg" alt="Generated A5 FIM rally roadbook SVG page" width="420" />
</p>

</details>

### CLI Reference

```text
roadbooker --gpx FILE --out DIR [--osm | --no-osm] [--osm-provider overpass|osmapi]
           [--format svg|json] [--auto-rally-zones] [--pages-per-stage N]
           [--imagery] [--imagery-source esri] [--imagery-cache-dir DIR]
           [--ai-provider none|auto] [--debug] [--version]

roadbooker-sim [--gpx FILE] [--host 127.0.0.1] [--port 8765]
               [--osm | --no-osm] [--auto-rally-zones | --no-auto-rally-zones]
               [--no-browser] [--debug]
```

- **Library API:** `roadbooker.generate_roadbook(gpx_path, config)` and `roadbooker.render_roadbook_to_dir(gpx_path, out_dir, config)`.
- **Web simulator:** Side-by-side scrolling FIM roadbook + real map evaluator with replay (`1×–10×`), ODO drift simulation (`-5%..+5%`), Free Steer (`WASD`), Day/Night theme, and an `AA 16:9` head-unit preview frame.

---

## Tests & Quality

```sh
.venv/bin/python -m pytest -q          # Python test suite (102 tests)
.venv/bin/ruff check roadbooker tests  # Linter
node --test tests/test_sim_engine.mjs  # Web sim engine tests (6 tests)
./android/build.sh test                # Pure-Kotlin :core unit tests (GPX, OSM, RoutePlanner, MapLinkParser)
```

Android Auto template validation (`:app:testDebugUnitTest` — `NavigationTemplate`, `SearchTemplate`, `CarHudTripBuilder`) and 5-locale resource lint (`:app:lintVitalRelease`) also run inside the `roadbooker/android-sdk:36` Docker image.

## Documentation & License

- [`spec/`](spec/README.md) — FIM roadbook format, rendering, symbol catalog, notation, and OSM pipeline specifications
- [`spec/14-android-and-auto.md`](spec/14-android-and-auto.md) — Android Phone/Tablet & Android Auto (`v0.2.1`) architecture, Maps Share / `ACTION_NAVIGATE`, HUD sync & controls
- [`plan.md`](plan.md) — implementation roadmap (Phases 0–6 completed)
- **Contact & Beta Demo:** [stefano.pedretti@gmail.com](mailto:stefano.pedretti@gmail.com?subject=Roadbooker%20FIM%20Beta%20Access) · [GitHub Issues](https://github.com/stepedro83/roadbooker/issues)
- **Privacy:** Zero ads, zero tracking, zero developer servers. See [`android/play-store/privacy-policy.md`](android/play-store/privacy-policy.md).
- **License:** [GNU General Public License v3.0](LICENSE)
