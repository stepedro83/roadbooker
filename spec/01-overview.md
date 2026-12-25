# 01 — Overview

## Purpose

Roadbooker generates printable rally roadbooks that follow the FIM Cross-Country Rally World Championship specifications (2015, update 19 Jan 2015). A roadbook is a series of A5 pages, one per stage/leg, showing the route from a pilot's point of view: distances, curves, hazards, and notes.

## Scope

- Parse a GPX track (tracks, segments, points, waypoints, routes) as the primary input.
- Augment the track with OpenStreetMap (OSM) data: road classify, surface, hazards, landmarks.
- Compute per-segment cumulative distances and relative distances along the route.
- Render roadbook pages following the FIM layout (see 04-roadbook-format.md).
- Output SVG (and later PDF) files, page-per-stage.

## Non-goals (current stage)

- No map drawing (the roadbook is a numerical/arrow-based document, not a cartographic map).
- No real-time navigation or GPS tracking.
- No editing of tracks; the GPX is input, output is a derived document.
- No GUI; CLI/library only.

## Inputs

- `test/test1.gpx` (sample track, 5000+ points, 2008-era GPS log)
- OSM via `osmapi` (not yet installed; `gpxpy` is installed)
- FIM spec PDF in repo root (`FIM Cross Country Rally Regs - 2015 - roadbook specifications.pdf`)

## Outputs

- `./out/*.svg` — one SVG per roadbook page, A5 format
- (optional) a printed PDF via SVG-to-PDF conversion
