# 13 — Newer / more detailed FIM & FIA roadbook specs

Found during a research pass (2026-12-22). The repo's own PDF (`FIM Cross Country Rally Regs - 2015 - roadbook specifications.pdf`, pp. 85–87, update 19 January 2015) is **the oldest reference** — raster, black/white, no color rules, no waypoint color codes. Two newer/more detailed documents supersede or extend it:

## 1. FIM Cross-Country Rallies World Championship Regulations — update 26 February 2020

Source: `fim-moto.com/fileadmin/library/65.800.01_2020_FIM_Cross-Country_Rallies_World_Championship_Regulations__updated_26.02.2020.pdf` (121 pages).

Changes/details vs the 2015 spec:

- **Road Book definition (Art. 80.11.5, p. 36):** paper roll, size **A5**, max **5 horizontal lines** of distances, drawings and information, containing characteristic notes + compulsory waypoints (WPV, WPM, WPE, WPS, WPC, DZ, FZ, CP); "opened and swept" route only; first road book must include a complete symbol list; stage roadbook first pages carry a stage description; symbols & descriptions must be in **two languages minimum, including English**; modifications must be signed by the Clerk of the Course and posted on the official board the day before the stage; possession of maps/satellite photos is permitted (organisers may not hand out satellite photos — only their own notes).
- **Waypoints (Art. 80.11.3, p. 37):** WPV (visible, coords shown, 200 m), WPE (eclipse, 200 m), WPM (hidden/WPM, coords hidden, GPS directs only within 800 m), WPS (security, coords not shown, validation at 90 m — required for Danger 3), WPC (control, 300 m), plus DZ/FZ speed-control zone points; all numbered chronologically on roadbook and GPS.
- **Electronic road book (Art. 80.11.5):** optional in 2020; no protest accepted about its availability/use; "Selective Section or Road Section running on an existing track will feature as a **solid line**; off-track as a **broken line**."
- **Speed control zones (Art. 80.16):** DZ (start), FZ (end), speed limit in roadbook; 90 m deceleration/acceleration zones; DZ orange, FZ green (per FIA doc).
- **Dangers (Art. 80.11.5):** Danger 3 (!!!) must be a WPS; odometer recalibrated in the box before the danger.
- **New symbol catalog (FIM Appendix, p. 97):** the **2020 color symbol set** — far more detailed than the 2015 black/white table: categorized page with ~80 icons (TRACKS, ZONES, SAFETY, WAYPOINTS, DIRECTION, ON TRACK, SYMBOLS, ABBREVIATIONS, DUNES/SAND). This replaces the 2015 symbol catalog (see spec/10).
- **Terminology (p. 89):** redefines roadbook/SS/WPS/WPC/WPE/WPM etc.

## 2. ASO — FIA Cross-Country Rally — Road Book guide (ANNEXE III, published 08.12.2022)

Source: `storage-aso.lequipe.fr/ASO/motorSports_ccr/guide-lecture-rb.pdf` (French + English, 5 pages: pp. 94–98).

This is the **most detailed and modern** roadbook specification. Key rules:

### General requirements (5.1)
- Distributed per Stage (each stage has its own roadbook, easily distinguishable).
- **Color on white background**; symbols/texts/colors must match the FIA lexicon + template (size and color).
- All text in English only.
- All pages numbered (completeness check).
- Digital or paper.

### Digital (5.2)
- Unlocked by organiser-provided code; start-of-stage code unlocks until **TC DSS**, then until end of stage; SS unlock codes differ from motorbike competitors' codes.

### Paper (5.3)
- A5 format; bound on the **upper side**, metal or other strong binding opening at 360°; single-sided printing; ≥90 gsm paper; changed pages issued in A5; new notes from opening crew highlighted.

### Information provided (5.4)
- Accident procedure + phone numbers; itinerary; nature description of the SS; waypoint list **without coordinates** (class order); assistance/refuelling zone scheme; alternative itineraries + exit points; bivouac plan; list of non-standard symbols.

### Layout model (5.5)
- Page number; header with section number, name, total km; total km from first box of each page to SS/liaison arrival (section km in the matching box); partial km; WP symbol location; diagram box; description box; WP number location.
- **No more than 1 header line + 5 instruction lines** per page (distance/diagram/description boxes).
- All boxes must have the same dimensions as Diagram 1.
- FIA recommends a single common software for all organisers.

### Indications (5.6, 5.12)
- Track line in **blue** including the arrow; km position pinned in each box; distances highlighted in **blue**; **never** use a solid track line in off-road sections; rivers drawn in proportion.
- Sandy areas yellow; water blue.
- Important info (e.g. "QT PP") in **red**.
- Never duplicate info in diagram & description boxes; never use "X"/"Z" placeholders.
- Distances ≤ 400 m described in one diagram box; longer distances → new box line.
- If < 300 m to the next box: previous distance box marked with vertical arrow, current distance box highlighted **green**.

### Modifications (5.7) — "MODIF"/"NEW NOTE", highlighted text.

### Danger indication (5.8)
- Level 3 (!!!) always a WPS; red frame around all three boxes for !!!; marks only in diagram box (never description); red & same size; no "!+" subdivisions; ditches/holes/steps in red.

### Speed zones (5.9)
- Orange frame around all boxes in the zone; DZ orange fill, FZ green fill; DZ/FZ marked in the distance box like WPs; speed shown in description box; first FZ omitted if zone start == previous FZ.

### CP indication (5.10)
- Pink frame around diagram box; CPs pink in diagram box; stamp symbol in distance box like WPs (pink-fill circle).

### Bearing/heading (5.11)
- Only necessary caps; standard text size; caps at waypoints in diagram box; follow caps in description box (max 2); no follow cap across different pistes/oueds; text highlighted; number only (no degrees, e.g. "125"); "A" = average, "C" = calculated.

### Waypoint indication (5.12)
- WPs marked only in the distance box, next to the partial km.
- WPs marked **M, C, S, N, V, E** in a circle (not full WPM/WPC/WPS/WPN/WPV/WPE).
- WP number always indicated and never changed; extras numbered lastWP.1, lastWP.2, …
- Color codes (text/circle, circle background, distance box background):
  - WPN — blue / white / pink
  - WPV — black / cyan blue / light blue
  - WPE — black / blue / white
  - WPS — black / red / light red
  - WPM — black / cyan blue / light blue
  - WPC — black / yellow / light yellow
- All WPs assigned to a roadbook box.

## Impact on the project

- **Spec/04** (roadbook format) should be updated: color-on-white, blue track line + blue distances, red dangers, orange speed zones, pink CPs, waypoint color codes, English-only text, A5, 5 instruction lines, 300 m / 400 m rules. The repo PDF is superseded.
- **Spec/10** (symbol catalog): the 2020 FIM color catalog replaces the 2015 black/white catalog as the target set. The 2020 catalog is what `svg/` should render.
- **Spec/11** (notation): add waypoint color codes + the 400 m / 300 m / 5-line / no-duplicate-info rules.
- The **2015 layout metrics** (40/47/47 mm, 34 mm rows, 20 mm footer, Arial black T.26 etc.) remain the closest transcription of the actual layout, but they are unverified for 2020/2022 — flag as provisional.

## Recommendation

Adopt a two-track strategy:
1. **Layout basis:** the 2015 spec PDF for grid metrics (closest to a working A5 layout), flagged provisional.
2. **Content/semantics basis:** the FIM 2020 regulations + ASO 2022 guide — colors, waypoint codes, dangers, zones, CPs, headings, English text — as the normative rules.

This keeps rendering feasible while honoring current regulations.
