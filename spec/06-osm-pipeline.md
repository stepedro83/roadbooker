# 06 — OSM pipeline

## Role of OSM

OSM supplies road-graph topology, surface classification, speed limits, hazards, and navigation landmarks that cannot be inferred from GPX geometry alone:

- **Road graph & intersections:** way connectivity and outgoing `branch_bearings` (rendered as accurate multi-branch junction tulips instead of blind arrows).
- **Road type & surface:** `highway=primary|secondary|tertiary|unclassified|residential|service|track|path|cycleway`, `surface=gravel|dirt|sand|asphalt|paved|...`, `tracktype=grade1..5`, `ref`, `name`.
- **Speed limits:** `maxspeed` tags converted to km/h (`DZ` / `FZ` speed zones).
- **24 landmark categories:** buildings, forests/woods, trees, water/rivers/streams, **fords**, bridges, tunnels, gates, barriers/bollards, cattle grids, railways, powerlines, peaks, saddles, viewpoints, cairns, crosses/shrines, villages/hamlets, farms, ruins, towers, parking, fuel, and camping.
- **Hazards & access:** `hazard=*`, `ford=yes`, `bridge=yes`, `tunnel=yes`, `access=private|no`, steep grades.

## Data sources

- **Primary (default):** **Overpass API** (`OverpassProvider` in Python `roadbooker/osm.py`; `OverpassClient` in Kotlin `:core`). Queries the track bounding box corridor expanded by `osm_bbox_margin_ratio` (`0.25`) in a single batched request (ways + centers for landmarks).
- **Optional legacy fallback:** `osmapi` (`--osm-provider osmapi` in Python, installed via `pip install -e '.[osm]'`).
- **Offline disk caching:** On Android (`RoadbookRepository`), OSM responses are cached permanently per imported track so riding works 100% offline.

## Elastic road snapping & junction matching

To absorb consumer GPS jitter without falsely jumping off-track:

- **Elastic snapping (`osm_snap_radius_m = 120.0 m`):** snaps track points to the nearest matching road/track way with hysteresis/elasticity, preventing spurious `OFF_TRACK` flaps caused by minor GPX error.
- **Junction matching (`osm_junction_radius_m = 50.0 m`):** associates intersections with track turns and records real `branch_bearings` plus surface kind per branch (`ROAD` / `TRACK` / `OFF_TRACK`).
- **Turn noise reduction:** gentle bends without an OSM junction (`< simple_turn_threshold_deg = 75°`) are suppressed so roadbooks stay clean and actionable.
- **Landmark projection (`osm_search_radius_m = 500.0 m`):** attaches nearby landmarks with relative side (`L` / `R` / `X`) and distance hint.

## Output

- Per-point/per-element `OsmContext`: `{highway, surface, tracktype, name, ref, maxspeed, hazards[], notes[]}` plus junction `branch_bearings` and `LandmarkHint` tuples (`kind`, `side`, `distance_m`, `label`).
- Digital JSON and Android surfaces also expose surface-coded track polylines (`ROAD` blue, `TRACK` orange, `OFF_TRACK` dashed purple).

## Fallback

When OSM is disabled (`--no-osm`), unavailable, or offline:
- Emit the roadbook from GPX geometry alone (`osm_available = False`).
- Python CLI logs warning `osm=unavailable`.
- Android displays the `GPX ONLY` badge and allows one-tap **Enrich Current Stage with OSM** later in Library.
