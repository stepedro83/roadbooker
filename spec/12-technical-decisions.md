# 12 — Technical decisions

High-level technical choices for roadbooker, with rationale and alternatives rejected.

## Runtime & language

- **Python 3.11+** (venv is 3.15.2; target 3.11+ for broad availability). Pure Python, no native extensions required for core rendering.
- **Rejected:** Python 2, or a compiled tool. The core is I/O + arithmetic; the Python speed is fine for ~10³ points.
- **Rejected:** Node.js / Java. The repo's existing sample uses `gpxpy` (Python); keep one ecosystem.

## Dependencies (minimal, current vs planned)

| Dependency | Status | Role | Reason |
|---|---|---|---|
| `gpxpy` 1.6.2 | installed | GPX parsing | Library idiomatic with the repo's existing stub; no native deps |
| `pymupdf` 1.28.2 | installed | Dev/inspection tool (PDF rendering of FIM spec) | Dev-only; not needed at runtime |
| `osmapi` | **not installed** | OSM enrichment | Already imported in `roadbooker.py`; install before Phase 3 |
| `pytest`, `ruff` | to add | Testing/lint | De-facto standard for pure-Python libraries |
| `cairosvg`/`rsvg`/`wkhtmltopdf` | **optional** | SVG→PDF | Only needed if PDF export is added (Phase 4); kept optional |

**Dependency policy:** nothing new without a recorded reason; dev tools stay dev-scoped.

## Geometry

- **Haversine** for point-to-point distance (spherical Earth), **bearing** via atan2 formula for heading.
- Heading delta: normalized signed difference of bearings, in degrees, in [-180, 180].
- **Rejected:** Vincenty/geodesic (overkill for rally roadbooks at ~5 mm accuracy); planar equirectangular (inaccurate at high latitude, rally tracks in mountainous regions).
- **Accuracy target:** ~1 m per point, cumulative error < 0.5 % over a long track.

## Data model & immutability

- Plain dataclasses (no ORM), `float` lat/lon, `decimal`/`Decimal` not required (2-decimal display only).
- Single-pass list processing; stable sort by `cum_km`; no mutation after normalization.
- **Rejected:** persistence layer/DB — output is a derived document, not a stored dataset.

## GPX parsing

- `gpxpy` for parsing; validate + normalize in `gpx.py` (flatten tracks→segments→points, handle waypoints/routes).
- Lenient: skip broken/invalid points (missing lat/lon), log warning, never crash on one bad row.
- **Rejected:** regex XML parsing. gpxpy handles namespaces and malformed files.

## Rendering

- **Stdlib-only SVG emission** (string templates / f-strings) for the MVP: no native deps, deterministic, fully controllable.
- A5 viewBox in mm (`width="148mm" height="210mm" viewBox="0 0 148 210"`), color-on-white per FIA/ASO 2022 (`spec/04`, `spec/13`), font-family `Arial, Helvetica, sans-serif` (Arial black = bold weights).
- **Rejected:** matplotlib / cairo / pillow. Overkill, adds native dependency chains, and the layout is a fixed grid — strings are simpler and reproducible.

## Layout

- Fixed A5 grid computed in `layout.py` (`148 × 210 mm`: `7/7/8/10 mm` margins, `14 mm` header, `40/47/47 mm` columns × 5 rows × `32 mm`, `18 mm` footer — adjusted from the provisional 2015 `34 mm` / `19 mm` numbers so nothing overflows A5 bounds; see `spec/07-architecture.md`).
- **Rejected:** HTML/CSS layout + headless browser. Native render pipeline is harder to test headlessly and adds a large dependency.

## OSM enrichment

- `osmapi` (OSM API wrapper), bounding-box query around track extent, nearest-feature enrichment per segment (≤500 m).
- OSM is **optional**: `--no-osm` skips; on failure the roadbook still renders with geometry-only output.
- **Rejected:** direct Overpass API fetching — osmapi is the repo's declared dependency; use it. No ORM for OSM data.

## Route imagery (optional, spec/09)

- Tile fetching via **XYZ tiles** (Esri World Imagery, no API key), cached on disk (`cache/imagery/`).
- AI vision pass via **pluggable provider** (OpenAI-compatible vision API); API key always from env var (`ROADBOOKER_AI_KEY`) — never in code.
- Output cached by hash(track bounds + tile layer) so renders are deterministic when cached; failures degrade gracefully.
- **Rejected:** Google/Mapbox static maps as default (API keys, cost); hard-coded image URLs (breaks offline/deterministic tests).

## CLI

- **argparse** (stdlib), subcommand-free. Thin wrapper `roadbooker.py` calling `roadbooker.cli`.
- Exit codes: 0 success, 1 usage error, 2 bad input, 3 I/O failure (design contract).
- **Rejected:** click/typer — heavier dependency for a single command; stdlib argparse is sufficient at this scale.

## Error handling

- Typed exceptions (`InputError`, `OsmError`, `RenderError`); all user-facing errors are non-stack traces with a clear message.
- **Rejected:** broad `except Exception` swallowing. Narrow, actionable handling at CLI boundary.

## Determinism & testing

- No wall-clock / randomness in output; stable sorting; golden-file tests for rendering.
- Test suite: `pytest` unit tests (geometry, gpx, layout, render) + golden-file comparison against known-good SVG output.
- **Rejected:** snapshot tests with library-default output (no control); test-only mocks that hide real behavior.

## Packaging

- **pyproject.toml** (PEP 621), src-less layout (flat `roadbooker/` package), entry point `roadbooker` via console_scripts.
- **Rejected:** setup.py; requirements.txt-only (no packaging metadata).

## Performance

- 551-point track → trivial; aim for rendering well under a second for one stage.
- No numpy for a 1k-point arithmetic loop; only avoid per-point I/O.

## Security & privacy

- GPX/OSM data is public; imagery tiles are public (Esri terms apply); AI provider is the only external call that may carry track geometry — keep provider optional and configurable, document data flow.
