# 04 — Roadbook format (FIM Cross-Country Rally Regs, 2015 + newer sources)

Sources:
- `FIM Cross Country Rally Regs - 2015 - roadbook specifications.pdf` (FIM Appendices, pp. 85–87, update 19 January 2015) — **grid metrics (provisional)**
- FIM Cross-Country Rallies World Championship Regulations, update 26 February 2020 — **content/semantics (normative)** (spec/13)
- ASO/FIA Road Book guide, ANNEXE III, published 08.12.2022 — **layout & color rules (normative)** (spec/13)

> Grid metrics are the closest transcription of a working A5 layout but are **unverified** against the newer sources — treat as provisional. Color, waypoint codes, dangers, speed zones, CPs, bearings and waypoint numbering follow the newer specs.

## Page

- **Format:** A5.
- **Header (top strip):** page number (without the word "Page") + section/stage number & name + total stage km. Example (2015): `ETAPE: BOBO - BAMAKO - 861,40 km` | `SELECTION - SIKASSO - BOUBAOUGUO` | `SS : 647,90`.
- **Body rows:** 5 × `34 mm` (2015 metrics, provisional) — one header line + at most 5 instruction lines per page.
- All boxes must have the **same dimensions** (FIA Diagram 1).

## Grid metrics (provisional, 2015 PDF)

- Bottom label row (columns): `40 mm` | `47 mm` | `47 mm` — left = distance, middle = diagram (arrows/symbols), right = description/annotations.
- Margins: top `10 mm`; left `19 mm`; right `8 mm`; bottom `7 mm` (varies by row).
- Arrow cell heights: `7 mm` for arrow + text, `11 mm`/`7 mm` per annotation.
- Footer strip: `20 mm` (`21 mm` + `4 mm` cell widths).
- Marginal numbers: small tag in top-left corner of the row cell; e.g. `40`, `41`, `42` … pages increment.
- Footer: distance within stage + marginal number (e.g. `20,23` / `44`).

## Typography

| Style | Font | Size |
|---|---|---|
| Page title / SS | Arial black | T.26 / T.18 / T.11 / T.7 / T.10 |
| Big distances (row) | Arial (Bold) / Arial black | T.32 / T.26 |
| Small relative distances | Arial (Gras) / Arial (Bold) | T.11 / T.18 |
| Marginal number | Arial (Gras) | T.11 |
| Arrow cell | Arial black | T.26 |
| Right annotation / description | Arial black | T.18 |

"Arial black" = bold condensed Arial family; "Gras" = regular gray; "T.X" = text-size token. Rendering may use system Helvetica/Arial.

## Symbols & arrows

- Route/road-type: solid line for on-road sections, **broken line for off-track** (FIM 2020, Art. 80.11.5). Arrow drawn in **blue** (FIA 2022).
- Marginal number box: small square tag (e.g. `40`).
- Text annotations: FIM tokens (e.g. `C 30°`, `PP`, `TDSPP`, `AD et 150m`).
- Symbols are vector marks; exact shapes come from the **2020 color catalog** (spec/13 + spec/10); no raster assets in repo — must be recreated as SVG.

## Color (FIA/ASO 2022 guide — normative)

- **Color on white background.**
- Track line + arrow: **blue**. Never a solid track line in off-road sections.
- Distance indications: **blue** highlight. Kilometer position pinned/marked in each box.
- Sandy areas: yellow; water: blue; rivers drawn in proportion.
- Important information (e.g. `QT PP`): **red**.
- Dangers (!, !!, !!!): red, same size; in the diagram box only; ditches/holes/steps in red.
- Danger 3 (!!!): red frame around all three boxes + always an **WPS**.
- Speed zones: orange frame around all boxes; DZ circle orange fill, FZ circle green fill; speed in the description box.
- CPs: pink frame around diagram box; CP indicated in pink.
- Waypoints: M/C/S/N/V/E in a circle — color codes in spec/11.
- Modifications: "MODIF" / "NEW NOTE" highlighted text.
- 300 m rule: if < 300 m to next box, previous distance box marked with a vertical arrow + green-highlighted distance box.

## Layout rules (FIA/ASO 2022 guide — normative)

- Header: page number + section/stage number & name + total stage km. Page numbering mandatory (completeness check).
- **English text only.**
- Never duplicate information between diagram and description boxes; never use "X"/"Z" or placeholders.
- Distances ≤ 400 m: one diagram box; longer distances: new box line.
- Max 2 follow-caps per description box; no follow cap across different pistes/oueds.
- Never put solid track line for off-road sections.

## Known gap

The repo PDF has **no vector assets** — the FIM figures are raster/scanned. Implementation must recreate symbols from scratch (see spec/10 and the 2020 color catalog).
