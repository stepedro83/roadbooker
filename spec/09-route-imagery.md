# 09 — Route imagery (optional, non-FIM)

Roadbooker generates a numerical, FIM-compliant roadbook. Aerial/satellite imagery of the track is an **optional** augmentation — not part of the FIM spec — added for two purposes:

1. **Embedded visual strip per page** — a small satellite/aerial excerpt of the stage embedded in the roadbook, for pilots who want a visual aid.
2. **AI vision hazard annotation** — use the imagery as input to a vision-capable AI pass to detect hazards/surfaces/features along the track, feeding the text annotations (e.g. "MOU / SOFT", "AD et 150m", "S").

## Constraints

- **No FIM compliance change**: the imagery strip is clearly marked as a non-standard visual aid, outside the FIM layout.
- **Determinism**: AI vision output is not reproducible run-to-run. Results must be cached (hash of track bounds + tile layer) and stored in-repo or in a cache directory so golden-file tests remain stable.
- **Degradation**: if image fetch or AI vision fails, the roadbook still renders with geometry + OSM annotations only (existing behavior).
- **No new hard dependencies**: image sources via HTTP; AI provider is pluggable (default: any OpenAI-compatible vision API).

## Sources (candidates)

| Source | Type | Notes |
|---|---|---|
| Esri World Imagery (XYZ tiles) | Aerial/satellite | Freely tileable, no key |
| OpenTopo / OSM-compatible tiles | Map/satellite mix | Map-style, less "aerial" |
| OSM photo features (`flickr`, `wikimedia` tags) | Real aerial photos | Only where photos exist; patchy |

Recommendation: **Esri World Imagery XYZ tiles** as default; OSM photo features as secondary enrichment where present.

## Pipeline (optional stage, after OSM)

```
[bounds of stage] → fetch/stitch aerial tiles → [stage image]
                 → AI vision pass → [hazard/surface/landmark notes] 
                 → feed into analysis (annotations)
                 → [stage image also cached]
Page render: embed [stage image] strip (if enabled) + text annotations
```

## Data contracts

`StageImagery`
- `bounds: (min_lat, min_lon, max_lat, max_lon)`
- `image_path: str` (cached PNG)
- `ai_notes: list[str]` (validated output, e.g. ["AD et 150m", "MOU / SOFT"])
- `ai_confidence: float`
- `source: str` (tile source / cache key)

## Configuration

- `--imagery` (default off): enable route imagery (embed + AI).
- `--imagery-source` (default `esri`): tile source.
- `--imagery-cache-dir` (default `./cache/imagery`): cached tiles/stage images.
- `--ai-provider` (default `auto`): vision provider; `none` = embed image only, no AI pass.
- AI provider requires its own API key; never hard-coded (env var, e.g. `ROADBOOKER_AI_KEY`).

## Testing

- Unit tests: bounds computation, tile stitch (synthetic), cache keying, AI-output validation.
- Integration test: cached image + validated notes render into a page; deterministic hash of output given cached input.
- Golden test: `test/test1.gpx` + cached imagery → stable render.

## Not in scope

- Cartographic map drawing (numerical roadbook stays the core output).
- Live satellite imagery of real-time weather.
- Multi-stage video/tours.
