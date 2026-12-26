# Roadbooker — Implementation Plan

> **Authoritative architecture & contracts:** [spec/07-architecture.md](spec/07-architecture.md)
> Implement tasks strictly in order (bottom-up along the dependency DAG). Do not start a task until the previous task's verification command passes.

## Current Repo State (2026-12-26)

- **Python engine (`roadbooker/`):** Phases 0–4 completed (**102 `pytest` tests + `ruff` green**), including Overpass OSM default enrichment, elastic road snapping, multi-branch junction tulips, 24 landmark categories, high-sunlight single-border A5 SVGs (`test/golden/page-1..2.svg`), optional route imagery, and digital JSON export.
- **Web simulator (`roadbooker/web/`, `roadbooker-sim`):** Completed (**6 `node --test` tests green**), side-by-side scrolling FIM roadbook + real OSM map evaluator with Day/Night theme, ODO drift simulation, Free Steer, and `AA 16:9` head-unit preview.
- **Android Phone/Tablet & Android Auto app (`android/`, `ch.pedretti.roadbooker`):** Shipped **`v0.2.1` (`versionCode = 12`)** on Google Play Internal Testing — pure-Kotlin `:core`, Compose Landscape FIM Tower, interactive OpenTopoMap/OSM/Satellite map, offline OSM cache, direct `.gpx` open/share, on-device Auto-Routing (`Valhalla`/`OSRM`/`Nominatim`/`Direct CAP`), **Google Maps Share / `geo:` / Android Auto voice `ACTION_NAVIGATE`**, Live-GPS-only Android Auto cockpit with `NavigationManager` HUD/cluster sync, steering-wheel `MediaSession` & Bluetooth handlebar controls, and 5-language UI localization (`en`/`it`/`de`/`fr`/`es`).
- See [spec/14-android-and-auto.md](spec/14-android-and-auto.md) for the authoritative Android & Android Auto specification.

## Rules for Implementing Agents

1. **Follow `spec/07-architecture.md` verbatim** for module names, dataclass fields, function signatures, A5 coordinates, color palette, and exit codes.
2. **Respect the dependency DAG:** Layer 0 (`errors`, `config`, `models`) imports stdlib only. Never introduce circular imports.
3. **Keep functions small and pure** wherever possible; all I/O belongs in `gpx.py`, `osm.py`, `imagery.py`, `__init__.py`, and `cli.py`.
4. **English-only output** on rendered roadbook pages, European decimal comma (`12,30`), color-on-white per FIA/ASO 2022 (`spec/04`, `spec/13`).
5. **Run `pytest` after every task** and fix all failures before moving on.

---

## Phase 0 — Project Scaffolding

### Task 0.1 — Packaging & test runner setup
- **Files:** `pyproject.toml`, `roadbooker/__init__.py` (placeholder `__version__ = "0.1.0"`), `tests/conftest.py`.
- **Requirements:**
  - PEP 621 `pyproject.toml` with `requires-python = ">=3.11"`, runtime dep `gpxpy>=1.6`, optional dep `osm = ["osmapi"]`, dev deps `pytest`, `ruff`.
  - Console script entry point: `roadbooker = "roadbooker.cli:main"`.
  - `[tool.pytest.ini_options]` pointing `testpaths = ["tests"]`.
- **Verify:** `.venv/bin/python -m pytest` runs and collects 0 errors (install `pytest`/`ruff` into `.venv` if missing).

---

## Phase 1 — Layer 0 & Layer 1 Foundation (No OSM, No Rendering)

### Task 1.1 — Layer 0: `errors.py`, `config.py`, `models.py`
- **Files:** `roadbooker/errors.py`, `roadbooker/config.py`, `roadbooker/models.py`.
- **Spec:** `spec/07-architecture.md` §3, §4, §5.
- **Requirements:**
  - Implement all exception classes (`RoadbookerError`, `InputError`, `OsmError`, `ImageryError`, `RenderError`).
  - Implement `LayoutMetrics`, `ColorPalette`, `RoadbookConfig` as frozen dataclasses. Add `__post_init__` assertions on `LayoutMetrics` verifying horizontal sum == `148.0` mm and vertical sum == `210.0` mm.
  - Implement all enums and frozen dataclasses in `models.py`.
- **Verify:** `.venv/bin/python -c "import roadbooker.errors, roadbooker.config, roadbooker.models"` exits 0.

### Task 1.2 — Layer 1: `geometry.py` + unit tests
- **Files:** `roadbooker/geometry.py`, `tests/test_geometry.py`.
- **Spec:** `spec/07-architecture.md` §6.2.
- **Requirements:**
  - Implement `haversine_km`, `bearing_deg`, `heading_delta_deg`, `normalize_tracks`, `simplify_points` (iterative Ramer-Douglas-Peucker with `pinned_indices`).
  - Unit tests: known haversine pair (e.g. 1° lat ≈ 111.195 km), cardinal bearings (N=0, E=90, S=180, W=270), heading delta wrap-around (`350 -> 10 == +20`, `10 -> 350 == -20`), `normalize_tracks` monotonicity & `< 2` points raises `InputError`, `simplify_points` keeps endpoints, pinned indices, and sharp corners while dropping collinear noise.
- **Verify:** `.venv/bin/python -m pytest tests/test_geometry.py -v`

### Task 1.3 — Layer 1: `gpx.py` + unit tests
- **Files:** `roadbooker/gpx.py`, `tests/test_gpx.py`.
- **Spec:** `spec/07-architecture.md` §6.1.
- **Requirements:**
  - Implement `parse_gpx(path)` and `parse_gpx_string(xml_text, source_name)`.
  - Handle tracks/segments flattening, route fallback, waypoint parsing & `WaypointType` prefix detection, lenient skipping of invalid points with warning logs.
  - Raise `FileNotFoundError` for missing file, `InputError` for malformed XML or empty track.
  - Unit tests: parse `test/test1.gpx` (assert 1 track, 551 points), synthetic GPX with waypoints & invalid point, malformed XML -> `InputError`, missing file -> `FileNotFoundError`.
- **Verify:** `.venv/bin/python -m pytest tests/test_gpx.py -v`

---

## Phase 2 — Analysis, Layout, Symbols, SVG Rendering & CLI

### Task 2.1 — Layer 3: `analysis.py` + unit tests
- **Files:** `roadbooker/analysis.py`, `tests/test_analysis.py`.
- **Spec:** `spec/07-architecture.md` §6.4.
- **Requirements:**
  - Implement `classify_stage(stage, config) -> list[RoadbookElement]`.
  - Snap waypoints, simplify via `geometry.simplify_points`, emit START/FINISH, detect turns/grades/OSM notes, coalesce elements within `min_event_spacing_m`, recompute `rel_km`.
  - Unit tests: synthetic L-shaped 90° right turn, hairpin left turn, steep climb, waypoint snapping, coalescing close events, `test/test1.gpx` produces deterministic non-empty list (`>= 2` and `<< 551` elements).
- **Verify:** `.venv/bin/python -m pytest tests/test_analysis.py -v`

### Task 2.2 — Layer 3: `layout.py` + unit tests
- **Files:** `roadbooker/layout.py`, `tests/test_layout.py`.
- **Spec:** `spec/07-architecture.md` §6.5.
- **Requirements:**
  - Implement `format_km(value_km)` (European comma, 2 decimals) and `paginate_stage(stage, elements, config) -> list[RoadbookPage]`.
  - Enforce `<= 5` rows per page, exact `BoxRect` coordinates in mm, 300 m rule (`short_next_arrow` / `short_prev_highlight` across page boundaries too), sequential marginal numbers, `pages_per_stage` cap, footer counters.
  - Unit tests: `format_km` formatting, pagination of 1, 5, 6, 12 elements, 300 m rule within page and across page boundary, all `BoxRect`s stay within `[0..148] × [0..210]`.
- **Verify:** `.venv/bin/python -m pytest tests/test_layout.py -v`

### Task 2.3 — Layer 1: `symbols.py` + unit tests
- **Files:** `roadbooker/symbols.py`, `tests/test_symbols.py`.
- **Spec:** `spec/07-architecture.md` §6.6, `spec/10-symbol-catalog.md`.
- **Requirements:**
  - Implement `SYMBOL_REGISTRY` and `render_symbol(...)` for all MVP keys (`STRAIGHT`, `TURN_SLIGHT_LEFT/RIGHT`, `TURN_LEFT/RIGHT`, `HAIRPIN_LEFT/RIGHT`, `DSS`, `ASS`, `START`, `FINISH`, `CP`, `DZ`, `FZ`, `DANGER_1/2/3`, `UP_HILL`, `DOWN_HILL`, `BUMP`, `DIP`, `DITCH`, `BRIDGE`, `FORD`, `WATER_CROSSING`).
  - Blue track arrows; dashed stroke for `TrackSurfaceKind.OFF_TRACK`; safe fallback + warning for unknown keys.
  - Unit tests: every registry key renders well-formed SVG fragments (parseable when wrapped in `<svg>...</svg>`), `OFF_TRACK` includes `stroke-dasharray`, unknown key logs warning without raising.
- **Verify:** `.venv/bin/python -m pytest tests/test_symbols.py -v`

### Task 2.4 — Layer 3: `render.py` + unit tests
- **Files:** `roadbooker/render.py`, `tests/test_render.py`.
- **Spec:** `spec/07-architecture.md` §6.7, `spec/04-roadbook-format.md`, `spec/05-rendering.md`.
- **Requirements:**
  - Implement `render_page(page, config) -> str`.
  - Emit valid A5 SVG (`width="148mm" height="210mm" viewBox="0 0 148 210"`), FIA 2022 colors (blue track/distances, green <300 m highlight, red Danger 3 frame, orange speed zone frame, pink CP frame, colored waypoint circles), XML-escaped text, header, `<= 5` rows, footer.
  - Unit tests: parse output with `xml.etree.ElementTree.fromstring` (valid XML), verify `viewBox="0 0 148 210"`, verify deterministic byte-identical output on repeated calls, verify Danger 3 red frame & waypoint circle colors.
- **Verify:** `.venv/bin/python -m pytest tests/test_render.py -v`

### Task 2.5 — Layer 4: `__init__.py`, `cli.py`, `roadbooker.py` + CLI & golden tests
- **Files:** `roadbooker/__init__.py`, `roadbooker/cli.py`, `roadbooker.py`, `tests/test_cli.py`, `tests/test_golden.py`, `test/golden/page-1.svg`.
- **Spec:** `spec/07-architecture.md` §5, §6.8.
- **Requirements:**
  - Implement `generate_roadbook(...)` and `render_roadbook_to_dir(...)` in `roadbooker/__init__.py` (using `NullOsmProvider` when `config.use_osm` is False or before Phase 3).
  - Implement `cli.py` with `argparse` flags (`--gpx`, `--out`, `--osm/--no-osm`, `--pages-per-stage`, `--debug`, `--version`) and exact exit codes (`0, 1, 2, 3`).
  - Replace `roadbooker.py` body with thin wrapper delegating to `roadbooker.cli.main()`.
  - Add CLI tests (help, `--version`, missing file -> exit 2, invalid GPX -> exit 2, `--no-osm` renders `page-1.svg` -> exit 0).
  - Generate `test/golden/page-1.svg` from `test/test1.gpx` with `--no-osm --pages-per-stage 1` and add `tests/test_golden.py` asserting exact match.
- **Verify:** `.venv/bin/python -m pytest -v` and `.venv/bin/python roadbooker.py --gpx test/test1.gpx --out out/ --no-osm --pages-per-stage 1`

---

## Phase 3 — OSM Enrichment

### Task 3.1 — Layer 2: `osm.py` + mocked unit tests
- **Files:** `roadbooker/osm.py`, `tests/test_osm.py`.
- **Spec:** `spec/07-architecture.md` §6.3, `spec/06-osm-pipeline.md`.
- **Requirements:**
  - Implement `OsmProvider`, `NullOsmProvider`, `OsmapiProvider` (lazy-importing `osmapi` so `--no-osm` works even if `osmapi` is not installed), and `enrich_stage(stage, provider, config)`.
  - Wire `OsmapiProvider` into `roadbooker/__init__.py` when `config.use_osm=True` and `osm_provider is None`.
  - Unit tests using a fake `OsmProvider`: highway/surface classification (`ROAD`/`TRACK`/`OFF_TRACK`), 500 m radius cutoff, `OsmError` triggers `osm=unavailable` warning and returns unmutated stage with `osm_available=False`.
- **Verify:** `.venv/bin/python -m pytest tests/test_osm.py -v`

---

## Phase 3.5 — Route Imagery (Optional, Non-FIM)

### Task 3.5.1 — Layer 2: `imagery.py` + cached tests
- **Files:** `roadbooker/imagery.py`, `tests/test_imagery.py`.
- **Spec:** `spec/09-route-imagery.md`.
- **Requirements:**
  - Define `TileProvider` and `VisionProvider` protocols.
  - Implement disk caching keyed by `sha256(bounds + source)` under `config.imagery_cache_dir`.
  - Graceful fallback (`ImageryError` -> warning, `stage.imagery = None`).
  - Opt-in CLI flags: `--imagery`, `--imagery-source`, `--imagery-cache-dir`, `--ai-provider`.
  - Unit tests with synthetic cached PNG and mock `VisionProvider`.
- **Verify:** `.venv/bin/python -m pytest tests/test_imagery.py -v`

---

## Phase 4 — Polish & Quality Gates — [x] Completed

### Task 4.1 — Linting, docs, and editable install
- **Files:** `README.md`, `pyproject.toml`.
- **Requirements:**
  - Run `.venv/bin/ruff check roadbooker tests` and fix all warnings.
  - Editable install: `.venv/bin/pip install -e .` and verify `roadbooker --version` works on PATH.
  - Update `README.md` with actual CLI usage and quick-start examples.
- **Verify:** `.venv/bin/ruff check roadbooker tests && .venv/bin/python -m pytest -v`

---

## Phase 5 — Digital Roadbook, Overpass Graph & Live Web Simulator — [x] Completed

- Implemented `roadbooker/digital.py` (`--format json`, `--auto-rally-zones`) and `OverpassProvider` default (`roadbooker/osm.py`) with multi-branch junction tulips, `maxspeed` zones, 24 landmark categories, gentle-turn suppression (`simple_turn_threshold_deg = 75°`), and elastic road snapping (`osm_snap_radius_m = 120 m`).
- Implemented side-by-side live web simulator (`roadbooker/sim.py`, `roadbooker/web/`, `roadbooker-sim`) with real map tiles, replay (`1×–10×`), ODO drift, Free Steer (`WASD`), Day/Night theme, and `AA 16:9` head-unit preview (`node --test tests/test_sim_engine.mjs`: 6/6 passed).
- High-sunlight single-border visual overhaul across A5 SVGs (`#003EB3` deep blue, `#FFF05A` active yellow, enlarged CAP/ODO) and regenerated `test/golden/page-1..2.svg`.

---

## Phase 6 — Self-Reliant Android Phone/Tablet & Android Auto App — [x] Completed (`v0.2.1`)

- Pure-Kotlin `:core` engine mirroring GPX parsing (XML-safe, BOM-tolerant), Overpass OSM graph, analyzer, and `RallySimEngine`.
- Jetpack Compose phone/tablet app with Portrait cockpit, Landscape FIM Roadbook Tower (`BoxWithConstraints` full active-note visibility), interactive OpenTopoMap/OSM/Satellite map (`SlippyTileCache`), `FLAG_KEEP_SCREEN_ON`, direct `.gpx` open/share, and permanent offline OSM disk caching.
- Native Android Auto `CarAppService` (`NAVIGATION`, `minCarApiLevel = 2`, API 36 build in Docker `roadbooker/android-sdk:36`): icon-only `MapActionStrip`, Live-GPS-only policy (no `SIM`), `CarHudTripBuilder` + `NavigationManager` HUD/cluster sync, and `SearchTemplate` auto-routing.
- On-device Auto-Routing (`RoutePlanner.kt`: Nominatim, Valhalla Enduro/Backroads/Fast, OSRM fallbacks, offline Direct CAP, multi-waypoint support, persisted `lastRouteProfile`).
- External navigation import (`MapLinkParser.kt`): Google Maps Share (`maps.app.goo.gl`, EU consent unwrap, exact `!3d/!4d` pins, multi-stop `/maps/dir/`), `geo:` / `google.navigation:` URIs, OSM/Apple Maps links, and Android Auto voice `CarContext.ACTION_NAVIGATE`.
- Hardware controls: Bluetooth handlebar `KeyEvent` mapping + car steering-wheel `MediaSession` controls (`RallyMediaButtonController.kt`).
- 5-language localization (`en`, `it`, `de`, `fr`, `es`) via `locales_config.xml`.
- Automated Google Play Internal Testing releases up to **`v12 (0.2.1)`** (`ch.pedretti.roadbooker`).
