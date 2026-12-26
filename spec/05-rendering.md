# 05 — Rendering pipeline

## Pipeline stages

1. **Parse** — `gpxpy` (Python) / `GpxParser` (Kotlin) → `GpxData` (tracks, segments, waypoints, routes).
2. **Normalize** — flatten track points to a single list of `TrackPoint` per stage; compute `cum_km`, heading deltas, segment lengths.
3. **Enrich (optional)** — attach Overpass OSM (or `osmapi`) road graph, multi-branch junction bearings, speed limits, and 24 landmark kinds with elastic road snapping.
4. **Analyze** — classify elements: curves (suppressing gentle non-junction bends), junctions, steep grades, hazards, waypoints, speed zones (`DZ`/`FZ`), CPs, and landmark notes.
5. **Paginate** — pack elements onto pages (max 5 rows + footer). Assign marginal numbers, `SS`, page numbers, and `< 300 m` indicators.
6. **Render** — emit deterministic A5 SVG, digital JSON, or live canvas/Compose surfaces.
7. **Validate** — golden-file check against reference SVGs (`test/golden/page-1.svg`, `page-2.svg`), row heights, font sizes, and template constraint validation.

## SVG contract (A5 printable)

- Page: A5 (`width="148mm" height="210mm" viewBox="0 0 148 210"`, where 1 SVG user unit = 1 mm).
- Background: white. All text: `Arial, Helvetica, sans-serif` (bold condensed weights for high-sunlight readability).
- Single-border grid: eliminate redundant double borders and wasted padding for maximum clarity in bright sunlight.
- Layout (exact A5 arithmetic in `spec/07-architecture.md`):
  - Margins: left `7 mm`, right `7 mm`, top `8 mm`, bottom `10 mm`.
  - Header (`14 mm`): page number (without "Page") + stage number/name + total stage km.
  - Body: 3 columns (`40 / 47 / 47 mm`) × 5 rows (`32 mm` each) — distance cell / diagram cell / description cell.
  - Footer strip (`18 mm`): marginal number + cumulative/relative distance strip.
  - One header line + at most 5 instruction rows per page.
- Diagram cell content: vector arrow + multi-branch junction tulip + symbol set per FIM 2020 catalog (spec/10); track line deep **blue (`#003EB3`)**, solid on-road/track, broken dashed off-track; directional `L`/`R`/`X` landmark pictograms.
- Description cell content: enlarged integer CAP heading, concise uppercase English annotations, speed limit badges (`DZ`/`FZ`).
- High-sunlight color rules (`roadbooker/config.py`): deep blue track/distances (`#003EB3`), muted high-contrast text (`#222222`), blue total-km band (`#DCEBFF`), green highlight for `< 300 m` rule (`#C8F5C8`), red danger frame/icons (`#D40000`), orange speed zones (`#F57C00` / `#2E7D32`), pink CPs (`#E91E63`), sand yellow (`#FFF176`), water blue (`#64B5F6`).
- Waypoints: `M`/`C`/`S`/`N`/`V`/`E` circle with color codes (spec/11), marked in the distance box next to the partial km.

## Digital rendering targets

All digital targets share the same FIM high-sunlight palette plus active-row yellow highlight (`#FFF05A`) and enlarged CAP / blue **ICO ODO** readouts:

- **Web Simulator (`roadbooker/web/`)** — side-by-side scrolling FIM roadbook + real map evaluator with Day/Night toggle and `AA 16:9` head-unit preview frame.
- **Android Phone/Tablet (Compose `MainActivity.kt`)** — Portrait cockpit + **Landscape FIM Roadbook Tower** (`148 dp` high-contrast rows using `BoxWithConstraints` so the active highlighted note is always fully visible with zero clipping) + interactive Web Mercator slippy map (`OpenTopoMap` / `OSM` / `Esri Satellite`).
- **Android Auto (`TulipCanvasRenderer.kt`)** — hardware-accelerated surface canvas rendering 3-row rolling FIM roadbook on the right + instrument cluster on the left (`CAP`, `ODO`, `PART`, `km/h`, `ele`, `DZ`, `WP OPEN`, wheel-control mode badge), respecting `SurfaceCallback.onVisibleAreaChanged` safe insets and supporting Day/Night themes.

## Determinism

- No random ordering; stable sort by `cum_km`.
- No wall-clock timestamps embedded in SVG output.
- All floating-point formatting via fixed decimals (European comma).

## Testing

- Snapshot test: render `test/test1.gpx` → SVG, compare to stored golden SVGs (`test/golden/page-1.svg`, `page-2.svg`).
- Layout test: assert row count (≤5), footer presence, marginal numbering continuity, A5 bounds.
- Android Auto test: `CarTemplateValidationTest.kt` validates `NavigationTemplate` icon-only `MapActionStrip`, `SearchTemplate`, and `CarHudTripBuilder`.
