# Roadbooker — Specifications

Roadbooker generates FIM Cross-Country Rally roadbooks (2015/2020 regulations + ASO/FIA 2022 guide) as printable A5 SVGs, digital JSON, a live web simulator, and a self-reliant Android & Android Auto app (`ch.pedretti.roadbooker`).

## Reading order

1. [Overview](01-overview.md) — purpose, scope, non-goals
2. [Requirements](02-requirements.md) — functional & non-functional requirements
3. [Domain model](03-domain-model.md) — entities and invariants
4. [Roadbook format](04-roadbook-format.md) — FIM layout, geometry, typography
5. [Rendering pipeline](05-rendering.md) — A5 SVG, web simulator, phone & Android Auto surfaces
6. [OSM pipeline](06-osm-pipeline.md) — Overpass road graph, landmarks & elastic snapping
7. [Architecture & CLI](07-architecture.md) — Python + Android modules, data flow, interface
8. [Test data & validation](08-testing.md) — fixtures, Python/JS/Kotlin/Android Auto tests
9. [Route imagery (optional)](09-route-imagery.md) — aerial/satellite strip + AI vision annotation
10. [FIM symbol catalog](10-symbol-catalog.md) — full symbol set (best-effort transcription)
11. [Notation & numbering](11-notation-and-numbering.md) — distances, SS, marginal numbers, page numbering
12. [Technical decisions](12-technical-decisions.md) — runtime, dependencies, routing, Android Auto, security
13. [Newer / more detailed FIM & FIA specs](13-newer-specs.md) — FIM 2020 regulations + ASO/FIA 2022 roadbook guide (color, waypoint codes, dangers)
14. [Android & Android Auto app](14-android-and-auto.md) — Kotlin `:core`, Compose Tower, `CarAppService`, Maps Share / `ACTION_NAVIGATE`, HUD sync & hardware controls

See [plan.md](../plan.md) for the implementation roadmap.
