# 07 — Architecture & Implementation Contracts

This document is the authoritative engineering blueprint for `roadbooker`. It defines the package structure, dependency graph, data contracts, module interfaces, algorithms, layout geometry, error handling, and CLI contract so each module can be implemented and tested independently.

---

## 1. Package Layout & Dependency DAG

Use a flat `roadbooker/` package with a strict, acyclic dependency hierarchy (lower layers never import higher layers):

```
roadbooker/
  __init__.py      # Layer 4: Public API facade (generate_roadbook, render_roadbook_to_dir, __version__)
  cli.py           # Layer 4: argparse CLI (roadbooker), logging config, exit-code mapping
  sim.py           # Layer 4: local HTTP server & simulator API (roadbooker-sim)
  digital.py       # Layer 3: Digital roadbook JSON bundle builder & serializer
  analysis.py      # Layer 3: Track simplification & event classification -> [RoadbookElement]
  layout.py        # Layer 3: Pagination (<=5 rows/page), 300m/400m rules, box geometry -> [RoadbookPage]
  render.py        # Layer 3: Deterministic high-sunlight A5 SVG emitter -> str
  osm.py           # Layer 2: OsmProvider protocol, OverpassProvider (default), OsmapiProvider, elastic snapping
  imagery.py       # Layer 2: (Phase 3.5, optional) Tile fetch/cache & AI vision protocol
  gpx.py           # Layer 1: gpxpy wrapper & validation -> GpxData
  geometry.py      # Layer 1: Pure spherical math, normalization, Douglas-Peucker
  symbols.py       # Layer 1: FIM 2020 color SVG symbol primitives & directional landmark registry
  models.py        # Layer 0: Frozen dataclasses & enums (stdlib only)
  config.py        # Layer 0: Frozen RoadbookConfig, LayoutMetrics, ColorPalette (stdlib only)
  errors.py        # Layer 0: Typed exception hierarchy (stdlib only)
  web/             # Side-by-side live web simulator (index.html, dashboard.js, sim_engine.js, styles.css)

android/           # Self-reliant Android Phone/Tablet & Android Auto app (ch.pedretti.roadbooker, API 26-36)
  build.sh         # Docker build wrapper (roadbooker/android-sdk:36)
  core/            # Pure-Kotlin domain engine (zero Android deps)
    src/main/kotlin/ch/pedretti/roadbooker/core/
      Models.kt, Geometry.kt, GpxParser.kt, OverpassClient.kt, OsmGraph.kt,
      RoadbookAnalyzer.kt, RallySimEngine.kt, RoutePlanner.kt, MapLinkParser.kt
  app/             # Jetpack Compose + Foreground Service + Android Auto CarAppService
    src/main/java/ch/pedretti/roadbooker/
      ui/MainActivity.kt
      auto/RoadbookCarAppService.kt   # NavigationTemplate, CarHudTripBuilder, CarMenuScreen, CarRouteSearchScreen
      service/RallySessionManager.kt
      service/RallyLocationService.kt
      service/RallyMediaButtonController.kt
      canvas/TulipCanvasRenderer.kt
      canvas/SlippyTileCache.kt
      data/RoadbookRepository.kt
    src/main/res/xml/locales_config.xml   # 5 locales: en, it, de, fr, es
    src/test/java/ch/pedretti/roadbooker/auto/CarTemplateValidationTest.kt

roadbooker.py      # Thin root wrapper: delegates to roadbooker.cli.main()
pyproject.toml     # PEP 621 package metadata, console_scripts (roadbooker, roadbooker-sim), pytest/ruff config
tests/
  conftest.py      # Shared synthetic fixtures & mock providers
  test_geometry.py
  test_gpx.py
  test_osm.py
  test_analysis.py
  test_layout.py
  test_symbols.py
  test_render.py
  test_digital.py
  test_imagery.py
  test_sim.py
  test_sim_engine.mjs
  test_cli.py
  test_golden.py
```

### Dependency Rules
- **Layer 0** (`errors`, `config`, `models`): Python stdlib only.
- **Layer 1** (`gpx`, `geometry`, `symbols`): Layer 0 + `gpxpy` (only in `gpx.py`).
- **Layer 2** (`osm`, `imagery`): Layer 0–1 + optional external clients (`osmapi` only in `osm.py`).
- **Layer 3** (`analysis`, `layout`, `render`): Layer 0–2. No network or filesystem I/O.
- **Layer 4** (`__init__`, `cli`): Orchestrates Layers 0–3 and owns filesystem reads/writes.

---

## 2. End-to-End Pipeline

```
GPX file (Path)
  1. gpx.parse_gpx(path)                                   -> GpxData
  2. geometry.normalize_tracks(gpx_data)                   -> list[Stage]
  3. osm.enrich_stage(stage, provider, config)             -> Stage          (optional; no-op if disabled/failed)
  4. imagery.enrich_stage(stage, provider, config)         -> Stage          (Phase 3.5, opt-in)
  5. analysis.classify_stage(stage, config)                -> list[RoadbookElement]
  6. layout.paginate_stage(stage, elements, config)        -> list[RoadbookPage]
  7. render.render_page(page, config)                      -> str (SVG)
```

All stages after `parse_gpx` operate on immutable (`frozen=True`) dataclasses and produce deterministic output for identical inputs.

---

## 3. Data Contracts (`roadbooker/models.py`)

All models use `@dataclass(frozen=True)`. Collections use `tuple[...]` to guarantee immutability after construction.

### Enums & Literals

```python
class WaypointType(str, Enum):
    WPV = "V"   # Visible (200 m)
    WPE = "E"   # Eclipse (200 m)
    WPM = "M"   # Masked (200 m)
    WPS = "S"   # Security (90 m, mandatory for Danger 3)
    WPC = "C"   # Control (300 m)
    WPN = "N"   # Navigation

class DangerLevel(int, Enum):
    NONE = 0
    DANGER_1 = 1   # !
    DANGER_2 = 2   # !!
    DANGER_3 = 3   # !!! (red frame all 3 boxes + WPS)

class TrackSurfaceKind(str, Enum):
    ROAD = "road"           # Solid blue track line
    TRACK = "track"         # Solid blue track line (piste)
    OFF_TRACK = "off_track" # Broken/dashed blue track line (FIM 2020 Art. 80.11.5)

class ElementKind(str, Enum):
    START = "start"
    FINISH = "finish"
    CURVE = "curve"
    HAZARD = "hazard"
    WAYPOINT = "waypoint"
    SPEED_ZONE = "speed_zone"
    CP = "cp"
    NOTE = "note"
```

### Core Dataclasses

```python
@dataclass(frozen=True)
class RawPoint:
    lat: float
    lon: float
    ele: float | None = None
    speed_mps: float | None = None   # GPX 1.0 <speed> is m/s
    course_deg: float | None = None
    fix: str | None = None
    hdop: float | None = None
    time: datetime | None = None

@dataclass(frozen=True)
class Waypoint:
    name: str
    lat: float
    lon: float
    wp_type: WaypointType = WaypointType.WPV
    number: str = ""                 # Chronological: "1", "2", or "2.1"
    ele: float | None = None
    comment: str | None = None

@dataclass(frozen=True)
class GpxData:
    source_name: str
    tracks: tuple[tuple[RawPoint, ...], ...]   # One tuple of flattened points per <trk>
    waypoints: tuple[Waypoint, ...]
    routes: tuple[tuple[RawPoint, ...], ...]

@dataclass(frozen=True)
class OsmContext:
    highway: str | None = None
    surface: str | None = None
    name: str | None = None
    ref: str | None = None
    hazards: tuple[str, ...] = ()
    notes: tuple[str, ...] = ()

@dataclass(frozen=True)
class TrackPoint:
    lat: float
    lon: float
    ele: float | None
    cum_km: float                    # Monotonically non-decreasing from 0.0
    seg_km: float                    # Distance from previous point (0.0 for index 0)
    bearing_deg: float               # Outgoing bearing in [0.0, 360.0)
    heading_delta_deg: float         # Signed turn angle in [-180.0, 180.0]
    surface_kind: TrackSurfaceKind = TrackSurfaceKind.TRACK
    osm: OsmContext | None = None

@dataclass(frozen=True)
class StageImagery:
    bounds: tuple[float, float, float, float]   # (min_lat, min_lon, max_lat, max_lon)
    image_path: str
    ai_notes: tuple[str, ...] = ()
    ai_confidence: float = 0.0
    source: str = "esri"

@dataclass(frozen=True)
class Stage:
    index: int                       # 1-based stage index
    name: str                        # e.g. "STAGE 1"
    selection: str | None            # Optional sub-label
    distance_km: float               # Total stage distance (== points[-1].cum_km)
    ss_km: float                     # Selective section distance (defaults to distance_km)
    points: tuple[TrackPoint, ...]
    waypoints: tuple[Waypoint, ...] = ()
    osm_available: bool = False
    imagery: StageImagery | None = None

@dataclass(frozen=True)
class RoadbookElement:
    kind: ElementKind
    cum_km: float
    rel_km: float                    # Distance since previous element
    lat: float
    lon: float
    symbol_key: str                  # Key in symbols.SYMBOL_REGISTRY
    bearing_deg: int | None = None   # Integer cap [0, 359], rendered without '°' (FIA 2022)
    surface_kind: TrackSurfaceKind = TrackSurfaceKind.TRACK
    danger: DangerLevel = DangerLevel.NONE
    waypoint: Waypoint | None = None
    speed_limit_kph: int | None = None
    is_cp: bool = False
    annotations: tuple[str, ...] = ()  # Short uppercase English tokens (no duplicates with diagram)

@dataclass(frozen=True)
class BoxRect:
    x: float   # mm
    y: float   # mm
    w: float   # mm
    h: float   # mm

@dataclass(frozen=True)
class RoadbookRow:
    marginal_number: int             # 1-based sequential instruction index (configurable start)
    cum_km_display: str              # European comma, 2 decimals, e.g. "20,23"
    rel_km_display: str              # European comma, 2 decimals, e.g. "0,45"
    element: RoadbookElement
    short_next_arrow: bool           # True if next row is < 300 m away (vertical arrow in distance box)
    short_prev_highlight: bool       # True if this row is < 300 m after previous row (green distance bg)
    distance_box: BoxRect
    diagram_box: BoxRect
    description_box: BoxRect

@dataclass(frozen=True)
class RoadbookPage:
    page_number: int                 # 1-based; rendered as number without word "Page"
    total_pages: int
    stage_index: int
    stage_name: str
    stage_distance_display: str      # e.g. "12,45 km"
    ss_display: str                  # e.g. "SS : 12,45"
    rows: tuple[RoadbookRow, ...]    # 1..5 rows (invariant: len(rows) <= 5)
    footer_cum_display: str          # Cumulative km of last row on page
    footer_rel_display: str          # Relative km of last row on page
    footer_marginal: int             # Marginal number of last row on page
    imagery: StageImagery | None = None
```

---

## 4. Configuration & Constants (`roadbooker/config.py`)

```python
@dataclass(frozen=True)
class LayoutMetrics:
    # A5 portrait in millimeters (1 SVG unit == 1 mm)
    page_w_mm: float = 148.0
    page_h_mm: float = 210.0
    margin_left_mm: float = 7.0
    margin_right_mm: float = 7.0
    margin_top_mm: float = 8.0       # Upper binding margin (FIA 5.3)
    margin_bottom_mm: float = 10.0
    header_h_mm: float = 14.0
    row_h_mm: float = 32.0
    max_rows_per_page: int = 5
    footer_h_mm: float = 18.0
    col_distance_w_mm: float = 40.0
    col_diagram_w_mm: float = 47.0
    col_description_w_mm: float = 47.0
    # Invariant checks:
    # Horizontal: 7 + 40 + 47 + 47 + 7 = 148.0 mm
    # Vertical:   8 + 14 + (5 * 32) + 18 + 10 = 210.0 mm

@dataclass(frozen=True)
class ColorPalette:
    background: str = "#FFFFFF"
    grid_stroke: str = "#000000"
    text_primary: str = "#000000"
    text_muted: str = "#222222"
    track_blue: str = "#003EB3"
    distance_blue_bg: str = "#DCEBFF"
    short_green_bg: str = "#C8F5C8"
    danger_red: str = "#D40000"
    danger_light_red: str = "#FFD6D6"
    speed_orange: str = "#F57C00"
    speed_green: str = "#2E7D32"
    cp_pink: str = "#E91E63"
    cp_light_pink: str = "#FCE4EC"
    sand_yellow: str = "#FFF176"
    water_blue: str = "#64B5F6"
    wp_cyan: str = "#00BCD4"
    wp_light_yellow: str = "#FFF9C4"

@dataclass(frozen=True)
class RoadbookConfig:
    use_osm: bool = True
    osm_search_radius_m: float = 500.0
    osm_bbox_margin_ratio: float = 0.25
    simplify_tolerance_m: float = 25.0
    turn_threshold_deg: float = 25.0
    simple_turn_threshold_deg: float = 75.0
    steep_grade_pct: float = 12.0
    min_event_spacing_m: float = 100.0
    short_distance_rule_m: float = 300.0
    single_box_max_m: float = 400.0
    marginal_start: int = 1
    pages_per_stage: int | None = None    # None = render all pages; N = cap at N pages
    enable_imagery: bool = False
    imagery_source: str = "esri"
    imagery_cache_dir: str = "./cache/imagery"
    ai_provider: str = "none"
    osm_provider: str = "overpass"
    osm_junction_radius_m: float = 50.0
    osm_snap_radius_m: float = 120.0
    layout: LayoutMetrics = LayoutMetrics()
    colors: ColorPalette = ColorPalette()
```

---

## 5. Error Hierarchy & Exit Codes (`roadbooker/errors.py`)

```python
class RoadbookerError(Exception):
    """Base exception for all roadbooker errors."""

class InputError(RoadbookerError):
    """Invalid or empty GPX input, malformed coordinates, or bad CLI values."""

class OsmError(RoadbookerError):
    """OSM API query failure (caught and degraded to warning in pipeline)."""

class ImageryError(RoadbookerError):
    """Tile fetch or AI vision failure (caught and degraded to warning in pipeline)."""

class RenderError(RoadbookerError):
    """Unrecoverable SVG generation or validation failure."""
```

### CLI Exit Codes
| Code | Meaning | Trigger |
|---|---|---|
| `0` | Success | All requested pages rendered cleanly |
| `1` | Usage error | Invalid CLI flags (`argparse` error) |
| `2` | Bad input | `InputError` or missing GPX file |
| `3` | I/O or render failure | `OSError` writing output or `RenderError` |

Never emit partial/corrupted SVG files: render all pages in memory first, validate non-empty XML, then write atomically (or write only after rendering succeeds).

---

## 6. Module Contracts & Algorithms

### 6.1 `roadbooker/gpx.py`
- **Public API:**
  - `parse_gpx(path: str | Path) -> GpxData`
  - `parse_gpx_string(xml_text: str, source_name: str = "<memory>") -> GpxData`
- **Behavior:**
  - Raise `FileNotFoundError` if `path` does not exist; raise `InputError` on XML/GPX parse failure or if zero valid points exist across all tracks/routes.
  - Flatten each `<trk>`'s `<trkseg>`s in order into a single `tuple[RawPoint, ...]`. If `<trk>` is empty but `<rte>` exists, fall back to routes.
  - Lenient per-point validation: skip points with `lat is None`, `lon is None`, `abs(lat) > 90`, or `abs(lon) > 180`; log `WARNING` with point index.
  - Parse GPX `<wpt>` into `Waypoint` with sequential numbering (`"1"`, `"2"`, ...); infer `WaypointType` from name/comment prefix (`WPV`, `WPE`, `WPM`, `WPS`, `WPC`, `WPN`) defaulting to `WPV`.

### 6.2 `roadbooker/geometry.py`
- **Public API:**
  - `haversine_km(lat1: float, lon1: float, lat2: float, lon2: float) -> float` (Earth radius `R = 6371.0088 km`).
  - `bearing_deg(lat1: float, lon1: float, lat2: float, lon2: float) -> float` (initial forward azimuth in `[0.0, 360.0)`).
  - `heading_delta_deg(bearing_in: float, bearing_out: float) -> float` (signed turn angle in `[-180.0, 180.0]`; negative = left, positive = right).
  - `normalize_tracks(gpx_data: GpxData) -> list[Stage]`
  - `simplify_points(points: tuple[TrackPoint, ...], tolerance_m: float, pinned_indices: set[int] | None = None) -> list[int]`
- **Algorithms:**
  - `normalize_tracks`: for each track in `gpx_data.tracks`, compute `seg_km`, `cum_km`, `bearing_deg` (to next point; last point reuses previous bearing), and `heading_delta_deg` (`0.0` for first/last point). Raise `InputError` if a track has `< 2` points.
  - `simplify_points`: iterative Ramer-Douglas-Peucker using local equirectangular projection (origin = track centroid) returning sorted retained indices. Always retain `0`, `len(points) - 1`, and any index in `pinned_indices` (e.g., nearest point to each `Waypoint`).

### 6.3 `roadbooker/osm.py`
- **Public API:**
  - `class OsmProvider(Protocol): def fetch_bbox(self, min_lon: float, min_lat: float, max_lon: float, max_lat: float) -> list[dict]: ...`
  - `class OsmapiProvider`: thin wrapper around `osmapi.OsmApi().Map(...)`; raises `OsmError` on network/API error or bbox exceeding OSM API limits (`> 0.25 deg²`).
  - `class NullOsmProvider`: returns `[]` (used when `--no-osm` is set or in offline tests).
  - `enrich_stage(stage: Stage, provider: OsmProvider, config: RoadbookConfig) -> Stage`
- **Behavior:**
  - Compute track bbox + `config.osm_bbox_margin_ratio`.
  - Filter OSM features to keys: `highway`, `natural`, `historic`, `tourism`, `emergency`, `traffic`.
  - Keep `highway` in `{"primary", "secondary", "tertiary", "residential", "track", "path", "cycleway"}`.
  - Attach nearest matching feature within `config.osm_search_radius_m` to each `TrackPoint` as `OsmContext`.
  - Map `highway in {"primary", "secondary", "tertiary", "residential"}` -> `TrackSurfaceKind.ROAD`; `"track"` -> `TRACK`; `"path"` / none -> `OFF_TRACK`.
  - On `OsmError`: log `WARNING("osm=unavailable: %s", exc)` and return the original `stage` with `osm_available=False`. Never crash.

### 6.4 `roadbooker/analysis.py`
- **Public API:**
  - `classify_stage(stage: Stage, config: RoadbookConfig) -> list[RoadbookElement]`
- **Deterministic Algorithm:**
  1. Snap each `stage.waypoints` item to its nearest `TrackPoint` index -> `pinned_indices`.
  2. Run `geometry.simplify_points(stage.points, config.simplify_tolerance_m, pinned_indices)` -> `vertex_indices`.
  3. Always emit `ElementKind.START` at `vertex_indices[0]` (`symbol_key="DSS"`, `annotations=("START",)`).
  4. For each interior vertex `idx` in `vertex_indices[1:-1]`:
     - Compute `b_in` (prev vertex -> curr) and `b_out` (curr -> next vertex), and `delta = heading_delta_deg(b_in, b_out)`.
     - Classify turn symbol from `delta` if `abs(delta) >= config.turn_threshold_deg`:
       - `-60 <= delta <= -25` -> `"TURN_SLIGHT_LEFT"` (`"KEEP L"`)
       - `-120 <= delta < -60` -> `"TURN_LEFT"` (`"L"`)
       - `delta < -120` -> `"HAIRPIN_LEFT"` (`"TIGHT L"`)
       - `25 <= delta <= 60` -> `"TURN_SLIGHT_RIGHT"` (`"KEEP R"`)
       - `60 < delta <= 120` -> `"TURN_RIGHT"` (`"R"`)
       - `delta > 120` -> `"HAIRPIN_RIGHT"` (`"TIGHT R"`)
     - Check elevation grade across `[prev, curr]`: if both elevations present and segment length `>= 50 m` and `abs(grade_pct) >= config.steep_grade_pct`, attach `"UP_HILL"` or `"DOWN_HILL"` (and `DangerLevel.DANGER_1` if `>= 18%`).
     - Attach any OSM hazards/surface notes (uppercase English tokens, e.g. `"GRAVEL"`, `"SOFT"`, `"BRIDGE"`, `"FORD"`).
     - Attach any snapped `Waypoint` (if `danger == DANGER_3`, ensure `wp_type == WaypointType.WPS`).
     - If at least one condition triggered (turn, steep grade, OSM hazard/change, or waypoint), emit a `RoadbookElement` with `bearing_deg = round(b_out) % 360`.
  5. Always emit `ElementKind.FINISH` at `vertex_indices[-1]` (`symbol_key="ASS"`, `annotations=("FINISH",)`).
  6. **Coalesce** consecutive interior elements whose `cum_km` difference is `< config.min_event_spacing_m / 1000.0` (keep higher danger / waypoint, merge unique annotations, never merge START/FINISH).
  7. Recompute `rel_km` for each element (`0.0` for first, `curr.cum_km - prev.cum_km` for subsequent).
  8. Guarantee invariant: `elements` is sorted by `cum_km` ascending and `len(elements) >= 2`.

### 6.5 `roadbooker/layout.py`
- **Public API:**
  - `format_km(value_km: float) -> str` (European comma, 2 decimals, e.g. `12.3` -> `"12,30"`).
  - `paginate_stage(stage: Stage, elements: list[RoadbookElement], config: RoadbookConfig) -> list[RoadbookPage]`
- **Rules & Invariants:**
  - Chunk `elements` into pages of at most `config.layout.max_rows_per_page` (5) rows.
  - If `config.pages_per_stage is not None`, slice to `pages[:config.pages_per_stage]`.
  - Compute exact `BoxRect` coordinates in mm from `config.layout` for each row `r` in `0..len(chunk)-1`:
    - `row_y = margin_top_mm + header_h_mm + r * row_h_mm`
    - `distance_box = BoxRect(7.0, row_y, 40.0, 32.0)`
    - `diagram_box = BoxRect(47.0, row_y, 47.0, 32.0)`
    - `description_box = BoxRect(94.0, row_y, 47.0, 32.0)`
  - **300 m rule (FIA 2022):** for consecutive elements `i` and `i+1` (even across page breaks):
    - If `(elements[i+1].cum_km - elements[i].cum_km) * 1000.0 < config.short_distance_rule_m`:
      - Set `row[i].short_next_arrow = True`
      - Set `row[i+1].short_prev_highlight = True`
  - Assign sequential `marginal_number = config.marginal_start + global_row_index`.
  - Footer carries `cum_km_display`, `rel_km_display`, and `marginal_number` of the last row on the page.

### 6.6 `roadbooker/symbols.py`
- **Public API:**
  - `render_symbol(symbol_key: str, cx: float, cy: float, size_mm: float, surface_kind: TrackSurfaceKind, colors: ColorPalette) -> str`
  - `SYMBOL_REGISTRY: dict[str, ...]`
- **MVP Symbol Set (Phase 2):**
  - Navigation arrows (drawn in `colors.track_blue`, solid stroke for `ROAD`/`TRACK`, `stroke-dasharray="2.5,1.5"` for `OFF_TRACK`):
    - `STRAIGHT`, `TURN_SLIGHT_LEFT`, `TURN_LEFT`, `HAIRPIN_LEFT`, `TURN_SLIGHT_RIGHT`, `TURN_RIGHT`, `HAIRPIN_RIGHT`
  - Zone & event markers:
    - `DSS`, `ASS`, `START`, `FINISH`, `CP`, `DZ`, `FZ`
  - Hazards & terrain:
    - `DANGER_1` (`!`), `DANGER_2` (`!!`), `DANGER_3` (`!!!`), `UP_HILL`, `DOWN_HILL`, `BUMP`, `DIP`, `DITCH`, `BRIDGE`, `FORD`, `WATER_CROSSING`
  - Unknown `symbol_key`: render a fallback neutral marker + log `WARNING`; never crash.

### 6.7 `roadbooker/render.py`
- **Public API:**
  - `render_page(page: RoadbookPage, config: RoadbookConfig) -> str`
- **SVG Contract:**
  - Root element: `<svg xmlns="http://www.w3.org/2000/svg" width="148mm" height="210mm" viewBox="0 0 148 210">`
  - White background `<rect width="148" height="210" fill="#FFFFFF"/>`.
  - Font family: `Arial, Helvetica, sans-serif`.
  - Escape all dynamic text via `xml.sax.saxutils.escape`.
  - **Header (`y=8..22`):** page number (integer only, no word "Page"), stage name + total km, `SS : XX,XX`.
  - **Each row (`1..5`):**
    - Distance box: blue highlight band for total km (`cum_km_display`), green background if `short_prev_highlight`, vertical down-arrow if `short_next_arrow`, partial km (`rel_km_display`), marginal number tag top-left, waypoint circle badge (`M`/`C`/`S`/`N`/`V`/`E` with FIA 2022 colors) if `element.waypoint` is set.
    - Diagram box: vector symbol via `symbols.render_symbol(...)`, red `!`/`!!`/`!!!` if `danger > NONE`, pink frame if `is_cp`.
    - Description box: bearing cap number (no `°`) if set, uppercase English annotations (max 3 lines, clipped/sized to fit `47×32 mm`), speed limit text if `speed_limit_kph` is set.
    - Row-level frames: red outer frame around all 3 boxes for `DangerLevel.DANGER_3`; orange outer frame around all 3 boxes for `ElementKind.SPEED_ZONE`.
  - **Footer (`y=182..200`):** last row's `cum_km_display`, `rel_km_display`, and `marginal_number`.
  - Validate that output starts with `<svg` and ends with `</svg>`, otherwise raise `RenderError`.

### 6.8 `roadbooker/__init__.py` & `roadbooker/cli.py`
- **Public Library API (`roadbooker/__init__.py`):**
  ```python
  __version__ = "0.1.0"

  def generate_roadbook(
      gpx_path: str | Path,
      config: RoadbookConfig | None = None,
      osm_provider: OsmProvider | None = None,
  ) -> list[RoadbookPage]: ...

  def render_roadbook_to_dir(
      gpx_path: str | Path,
      out_dir: str | Path,
      config: RoadbookConfig | None = None,
      osm_provider: OsmProvider | None = None,
  ) -> list[Path]: ...
  ```
- **CLI (`roadbooker/cli.py` & `roadbooker/sim.py`):**
  ```
  roadbooker --gpx FILE --out DIR [--osm | --no-osm] [--osm-provider overpass|osmapi]
             [--format svg|json] [--auto-rally-zones] [--pages-per-stage N]
             [--imagery] [--imagery-source esri] [--imagery-cache-dir DIR]
             [--ai-provider none|auto] [--debug] [--version]

  roadbooker-sim [--gpx FILE] [--host 127.0.0.1] [--port 8765]
                 [--osm | --no-osm] [--auto-rally-zones | --no-auto-rally-zones]
                 [--no-browser] [--debug]
  ```
  - `--gpx` (required for `roadbooker`; optional for `roadbooker-sim`): path to GPX file.
  - `--out` (default `./out`): output directory; writes `page-1.svg`, `page-2.svg`, ... or digital JSON.
  - `--osm` / `--no-osm` (boolean optional action, default `--osm`).
  - `--osm-provider` (`overpass` default | `osmapi`).
  - `--format` (`svg` default | `json`).
  - `--auto-rally-zones`: synthesize rally waypoints & `DZ`/`FZ` speed zones when missing in the GPX.
  - `--pages-per-stage N` (optional int, `>= 1`; default `None` = all pages).
  - `--imagery`, `--imagery-source`, `--imagery-cache-dir`, `--ai-provider`: optional route imagery pass (`spec/09`).
  - `--debug`: set logging level to `DEBUG` (default `INFO`).
  - `--version`: print `roadbooker <__version__>` and exit `0`.
  - `roadbooker.py` at repo root: calls `raise SystemExit(main())`.
  - For Android Phone/Tablet & Android Auto architecture, see [`spec/14-android-and-auto.md`](14-android-and-auto.md).
