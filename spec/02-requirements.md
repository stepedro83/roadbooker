# 02 — Requirements

## Functional

FR-0 (normative, FIM 2020 + ASO 2022 — spec/13). Render a color-on-white A5 roadbook in English: one header line + ≤5 instruction rows per page; track line blue (solid on-road, broken off-track); blue distances; yellow sand; blue water; red important info/dangers (!!! red-framed around all three boxes + WPS); orange speed zones (DZ orange/FZ green); pink CPs; waypoints M/C/S/N/V/E in circles with color codes; English text only; pages numbered.
FR-1. Parse GPX 1.0 files: `trk`/`trkseg` points (lat, lon, elevation, speed, course, time), `wpt` waypoints, `rte` routes.
FR-2. Report per-point and per-segment derived metrics: cumulative distance, relative distance, heading changes, elevation deltas.
FR-3. Classify road segments (straight, curve left/right, descent, climb, surface/hazard notes) from geometry + OSM tags.
FR-4. Emit a roadbook page sequence per input stage: header (page number, stage name, distance, SS), body rows (distance block, arrow/symbol, annotation), footer with cumulative counter.
FR-5. Support the FIM symbol set (page 3 of the FIM spec) for annotations: curves, hazards, surfaces, notes, special events (TDSPP, CP1, etc.).
FR-6. CLI entrypoint (`roadbooker`) with flags: `--gpx`, `--osm` or `--no-osm`, `--out`, `--pages-per-stage`, `--debug`, `--version`.
FR-7. Emit accurate numeric formatting: European decimal comma (e.g. `647,90`), distances in km.

## Non-functional

NFR-1. Deterministic: same input → identical output (no random ordering, stable sort).
NFR-2. Testable: unit tests for geometry, parsing, and layout; golden-file tests for rendering.
NFR-3. Performance: a 5,000-point track must render in seconds, not minutes.
NFR-4. Memory: hold the parsed track and OSM extract in memory; avoid streaming hacks.
NFR-5. Portability: pure Python 3, no GUI, no native deps beyond gpxpy/pymupdf/osmapi.
NFR-6. Error handling: clear, actionable errors for missing files, invalid GPX, unreachable OSM.

## Out of scope

- Rally-specific timing tables (SS = start of selection) are computed from the track; no live timing feed.
- Non-FIM layouts (other rally series) are not supported initially.
