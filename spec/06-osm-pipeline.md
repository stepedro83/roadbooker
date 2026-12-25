# 06 — OSM pipeline

## Role of OSM

OSM is the source for road classification and hazard annotations that cannot be inferred from the GPX alone:

- Road type/surface: `highway=primary/secondary/tertiary`, `surface=gravel|dirt|asphalt`, `ref` (road number).
- Hazards: `emergency=yes`, `traffic=yes`, `tunnel=yes`, `bridge=yes`, `foot=yes`, `access=private|no`.
- Landmarks/markers: `natural=peak`, `natural=water`, `historic= monument`, `tourism=*`.
- Surface notes: e.g. "MOU / SOFT" (marsh/soft), "S" (solid), "AD et 150m" (avalanche/downhill warning).

## Data source

- `osmapi` (currently not installed; add to requirements).
- Query window: a bounding box around the track (lat/lon extent + 1.5× margin).
- For each `TrackSegment`, project the segment center onto OSM features within the query region and attach the closest classified feature.

## Filtering rules

- Keep only `highway`, `natural`, `historic`, `tourism`, `emergency`, `traffic` features.
- For each segment, nearest feature within `500 m` (default; configurable).
- Skip features whose `highway` tag is not in {primary, secondary, tertiary, residential, track, path, cycleway} unless the segment is a known track.

## Output

- Per-segment OSM context object: `{highway, surface, name, ref, hazards[], notes[]}`.
- Per-page annotation list: coarse-grained (e.g. `C 300° sur 10km`, `MOU / SOFT`, `AD et 150m`).

## Fallback

When OSM is unavailable / offline:
- Emit roadbook from GPX geometry only; annotate segments as `—` (no OSM context).
- CLI warning: `osm=unavailable`.

## Not in scope

- OSM-derived cartographic map drawing (roadbook is a numerical document).
- Real-time OSM updates (not needed for static rendering).
