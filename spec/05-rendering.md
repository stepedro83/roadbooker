# 05 — Rendering pipeline

## Pipeline stages

1. **Parse** — `gpxpy` → `GpxData` (tracks, segments, waypoints, routes).
2. **Normalize** — flatten track points to a single list of `TrackPoint` per stage; compute `cum_km`, heading deltas, segment lengths.
3. **Analyze** — classify elements: curves (heading delta > 15°), hazards (elevation change, surface notes from OSM), markers (waypoints), notes (text annotations).
4. **Paginate** — pack elements onto pages (max 5 rows + footer). Assign marginal numbers, SS, page numbers.
5. **Render** — emit SVG (A5 viewBox). One SVG per page.
6. **Validate** — golden-file check against FIM layout: row heights, font sizes, page count.

## SVG contract

- Page: A5 (`width="148mm" height="210mm" viewBox="0 0 148 210"`, where 1 SVG user unit = 1 mm).
- Background: white. All text: Arial/Helvetica (Arial black fallback: bold condensed sans).
- Layout (exact A5 arithmetic in `spec/07-architecture.md`):
  - Margins: left `7 mm`, right `7 mm`, top `8 mm`, bottom `10 mm`.
  - Header (`14 mm`): page number (without "Page") + stage number/name + total stage km.
  - Body: 3 columns (`40 / 47 / 47 mm`) × 5 rows (`32 mm` each) — grid of distance cell / diagram cell / description cell.
  - Footer strip (`18 mm`): marginal number + cumulative/relative distance strip.
  - One header line + at most 5 instruction lines per page.
- Arrow/diagram cell content: vector arrow + symbol set per FIM 2020 catalog (spec/10); track line **blue**, arrow blue; off-road sections broken line.
- Annotation cell content: FIM text token, e.g. `C 30°`, `SS`, `TDSPP`; danger/zone text red/orange/pink per FIA 2022.
- Color rules (spec/04): blue track/distances, yellow sand, blue water, red important info, green highlight for <300 m rule, orange speed zones, pink CPs.
- Waypoints: M/C/S/N/V/E circle with the color codes (spec/11), marked only in the distance box next to the partial km.
- Waypoint distance boxes: blue highlight for distance indication.

## Determinism

- No random ordering; stable sort by `cum_km`.
- No wall-clock timestamps embedded in output (except explicit metadata).
- All floating-point formatting via fixed decimals (European comma).

## Testing

- Snapshot test: render test1.gpx → SVG, compare to stored golden SVG.
- Layout test: assert row count (≤5), footer presence, marginal numbering continuity.
- Typography test: assert font families/sizes are the FIM tokens.
