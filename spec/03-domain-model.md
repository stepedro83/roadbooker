# 03 — Domain model

## Entities

### TrackPoint
- `lat: float`, `lon: float`, `ele: float | None`, `speed: float | None` (km/h), `course: float | None` (deg), `fix: str | None`, `hdop: float | None`, `time: datetime | None`
- Derived: `cum_km: float` (cumulative distance from track start), `heading_delta: float` (turn angle relative to previous point)

### TrackSegment
- `points: list[TrackPoint]`, `start: TrackPoint`, `end: TrackPoint`, `length_km: float`, `avg_course: float`

### Stage
- `name: str` (e.g. "ETAPE: BOBO - BAMAKO"), `selection: str` (e.g. "SIKASSO - BOUBAOUGUO"), `distance_km: float`, `SS: float` (cumulative distance at selection start), `tr_points: list[TrackSegment]`

### RoadbookElement
- `kind: Literal["distance","curve","hazard","note","marker","special"]`
- `cum_km: float`, `rel_km: float` (relative to stage start), `lat/lon` (optional), `symbol: str | None` (FIM symbol key), `text: str | None` (e.g. "C 30° sur 10km")

### RoadbookPage
- `page_number: int`, `stage: Stage`, `rows: list[RoadbookRow]` (max 5 + footer), `SS: float`

### RoadbookRow
- `marginal_number: int` (e.g. 40, 41 …), `dist_display: str` (e.g. "0,00"), `rel_display: str` (e.g. "20,23"), `arrow: str | None` (FIM symbol), `annotation: str | None` (e.g. "C 30° sur 10km")

## Waypoints (FIM 2020)

| Type | Validation radius | Notes |
|---|---|---|
| WPV (visible) | 200 m | Coordinates shown on roadbook |
| WPE (eclipse) | 200 m | Coordinates hidden; GPS directs after preceding WP |
| WPM (hidden/masked) | 200 m | Coordinates hidden; GPS directs within 800 m |
| WPS (security) | 90 m | Required for Danger 3 (!!!); coordinates not shown |
| WPC (control) | 300 m | Control; never off-track |
| WPN (navigation) | n/a | Navigation; FIA 2022 color: blue/white/pink |

Waypoints are numbered chronologically; extras append `.1`, `.2`, … (FIA 2022).

## Invariants

- `cum_km` is monotonically non-decreasing within a stage.
- A page has at most 5 rows (FIM layout: 5 × 34 mm + 20 mm footer).
- Page numbers, marginal numbers and SS are consistent across a multi-page stage.
- Distances are displayed with the European decimal comma (`647,90`).
- A `RoadbookPage` always ends at or before the stage end; the final page footer carries cumulative counters.

## Derived metrics

- Distance between points: haversine or spherical law of cosines (km).
- Heading delta: signed angle between bearing(p[i-1]→p[i]) and bearing(p[i]→p[i+1]), normalized to [-180, 180].
- Curve detection: heading delta > threshold (e.g. > 15° over a segment) → curve element.
- Elevation deltas: `ele` start→end per segment → climb/descent notes.
