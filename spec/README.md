# Roadbooker — Specifications

Roadbooker is a library that generates rally roadbooks (FIM Cross-Country Rally Regs, 2015) from OpenStreetMap data and a GPX track.

## Reading order

1. [Overview](01-overview.md) — purpose, scope, non-goals
2. [Requirements](02-requirements.md) — functional & non-functional requirements
3. [Domain model](03-domain-model.md) — entities and invariants
4. [Roadbook format](04-roadbook-format.md) — FIM layout, geometry, typography
5. [Rendering pipeline](05-rendering.md) — from track data to SVG/PDF output
6. [OSM pipeline](06-osm-pipeline.md) — OpenStreetMap analysis
7. [Architecture & CLI](07-architecture.md) — modules, data flow, interface
8. [Test data & validation](08-testing.md) — fixtures and acceptance checks
9. [Route imagery (optional)](09-route-imagery.md) — aerial/satellite strip + AI vision annotation
10. [FIM symbol catalog](10-symbol-catalog.md) — full symbol set (best-effort transcription)
11. [Notation & numbering](11-notation-and-numbering.md) — distances, SS, marginal numbers, page numbering
12. [Technical decisions](12-technical-decisions.md) — runtime, dependencies, geometry, rendering, OSM, imagery, packaging
13. [Newer / more detailed FIM & FIA specs](13-newer-specs.md) — FIM 2020 regulations + ASO/FIA 2022 roadbook guide (color, waypoint codes, dangers)

See [plan.md](../plan.md) for the implementation roadmap.
