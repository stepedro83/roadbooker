# 11 — Notation & numbering

All display values on a roadbook page follow these rules (FIM style, European notation).

## Distances

- Cumulative distance (SS, page header / right column): `SS : 647,90` — km with 2 decimals, decimal comma.
- Row distance (big cell, left): 2 decimals, e.g. `20,23`, `0,00`.
- Row relative distance (small footer cell): 2 decimals, e.g. `20,23`, `10,55`, `0,12`.
- Arrow cell text: `7 mm`, `11 mm` — units `mm`, integer.
- Marginal numbers: integers, e.g. `40`, `41`, `42` (see Marginal numbering).
- Etape label: `ETAPE: BOBO - BAMAKO - 861,40 km` — `km` unit, 2 decimals.

## Marginal numbers

- One marginal number per row.
- Page 1: marginal numbers start at 40 (example FIM page 1: `40`–`45`) and increment per row/page.
- The marginal number appears in a small tag in the top-left corner of the row cell.
- Bottom-left footer cell carries the relative distance of the last row on the page.

## Page numbering

- `PAGE N` shown in the header. Page 1 of a stage starts at `PAGE 1`; page 2 example: `PAGE 2-...` (the FIM example shows `PAGE 2` with continuation marker).
- `SS : cum_km` is the cumulative distance at selection start — constant across pages of one stage.

## Stage & selection labels

- Header: `ETAPE: <STAGE> - <distance> km` and `SELECTION - <SELECTION>` (e.g. `SIKASSO - BOUBAOUGUO`).
- If a stage has no selection, header omits selection (or shows `—`); selection is optional metadata, not mandatory.

## Arrow/annotation text

- Curve notes: `C 300°` / `C 30°` — letter `C` + angle in degrees + optional `sur 10km` suffix.
- Right column text: FIM tokens in Arial black (see spec/10-symbol-catalog.md), e.g. `S E3`, `TDSPP`, `TIGHT R.`, `AD et 150m`, `MOU / SOFT`, `PP`.
- Text annotations are short, uppercase, no punctuation (except degree sign `°` and slash `/`).

## Waypoints (FIA 2022)

- Marked only in the distance box, next to the partial km. Shown as **M, C, S, N, V, E** in a circle (instead of WPM, WPC, WPS, WPN, WPV, WPE). All waypoints except WPP must be marked.
- WP number always indicated and never changed; extras numbered `lastWP.1`, `lastWP.2`, ….
- Every WP assigned to a roadbook box.
- Color codes (text/ring, circle background, distance box background):
  | WP | text/ring | circle bg | distance box bg |
  |---|---|---|---|
  | WPN | blue | white | pink |
  | WPV | black | cyan blue | light blue |
  | WPE | black | blue | white |
  | WPS | black | red | light red |
  | WPM | black | cyan blue | light blue |
  | WPC | black | yellow | light yellow |

## Bearing (heading) notation (FIA 2022)

- Only necessary caps shown; standard text size.
- Caps at waypoints in the diagram box; follow-caps in the description box (max 2 per description box; no follow cap across different pistes/oueds — new box line needed).
- Text highlighted; **number only, no degrees** (e.g. `125`, not `125°`).
- `A` = average; `C` = calculated.

## Page structure (FIA 2022)

- One header line + at most **5 instruction lines** per page (distance / diagram / description boxes).
- English text only.
- Never duplicate information between diagram and description boxes; never use X/Z or placeholders.
- Distances ≤ 400 m: one diagram box; longer: new box line.
- If < 300 m to the next box: previous distance box marked with a vertical arrow + current distance box green-highlighted.

## Dangers & zones (FIA 2022)

- Dangers !/!!/!!! red, same size, diagram box only; ditches/holes/steps red.
- Danger 3 (!!!): red frame around all three boxes; always a WPS.
- Speed zones: orange frame around all boxes; DZ orange fill / FZ green fill; speed shown in description box; DZ/FZ marked in distance box like WPs; first FZ omitted if zone end == next zone start.
- CPs: pink frame around the diagram box; CP indicated in pink; stamp symbol in distance box (pink circle like WPs).

## Locale

- All numeric formatting: `de-DE`-style (decimal comma).
- Dates: ISO or FIM format (`19 January 2015`) only in metadata, not on pages.
- English text only (FIA 2022) — no French labels on pages.

## Errors

- Any missing/invalid value → render nothing for that cell; log a warning with the failing field name. Never invent values.
