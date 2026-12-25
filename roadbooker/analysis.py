"""Deterministic stage analysis: simplify, classify, coalesce."""

import logging
import re
from dataclasses import replace
from typing import Optional

from roadbooker.config import RoadbookConfig
from roadbooker.geometry import bearing_deg, haversine_km, heading_delta_deg, simplify_points
from roadbooker.models import (
    DangerLevel,
    ElementKind,
    LandmarkHint,
    RoadbookElement,
    Stage,
    TrackSurfaceKind,
    TulipBranch,
    Waypoint,
    WaypointType,
    default_waypoint_radii,
)

log = logging.getLogger(__name__)
_SPEED_RE = re.compile(r"\d+")

_LANDMARK_PRIORITY = {
    "FORD": 100,
    "BRIDGE": 95,
    "GATE": 92,
    "GRID": 90,
    "RAILWAY": 88,
    "FUEL": 85,
    "CHURCH": 80,
    "VILLAGE": 78,
    "RUINS": 75,
    "POWERLINE": 70,
    "TOWER": 68,
    "WATER": 65,
    "SPRING": 64,
    "PEAK": 62,
    "QUARRY": 60,
    "MONUMENT": 58,
    "CEMETERY": 55,
    "CAMP": 52,
    "HUT": 50,
    "CLIFF": 48,
    "BUILDING": 40,
    "FOREST": 35,
    "TREE": 30,
    "FENCE": 25,
}
_CROSSING_LANDMARK_KINDS = {"FORD", "GATE", "GRID", "BRIDGE", "RAILWAY", "FUEL"}
_LANDMARK_LABELS = {
    "BUILDING": "HOUSE",
    "WATER": "STREAM",
    "POWERLINE": "POWER LINE",
}


def _collect_tulip_landmarks(
    stage: Stage, idx: int, b_in: float
) -> tuple[LandmarkHint, ...]:
    """Gather nearby OSM landmarks within 150 m and compute side relative to b_in."""
    curr = stage.points[idx]
    n = len(stage.points)
    by_kind: dict[str, LandmarkHint] = {}
    for j in range(max(0, idx - 3), min(n, idx + 4)):
        cand = stage.points[j]
        if cand.osm is None or not cand.osm.landmarks:
            continue
        if abs(cand.cum_km - curr.cum_km) > 0.15:
            continue
        for lm in cand.osm.landmarks:
            if lm.lat is None or lm.lon is None:
                continue
            dist_m = haversine_km(curr.lat, curr.lon, lm.lat, lm.lon) * 1000.0
            if dist_m > 180.0 and lm.kind not in ("VILLAGE", "PEAK", "FUEL", "CHURCH"):
                continue
            if lm.kind in _CROSSING_LANDMARK_KINDS and dist_m <= 30.0:
                side = "ON"
            else:
                brg = bearing_deg(curr.lat, curr.lon, lm.lat, lm.lon)
                rel = heading_delta_deg(b_in, brg)
                if -150.0 <= rel <= -20.0:
                    side = "L"
                elif 20.0 <= rel <= 150.0:
                    side = "R"
                elif abs(rel) < 20.0:
                    side = "AHEAD"
                else:
                    side = "L" if rel < 0 else "R"
            prev = by_kind.get(lm.kind)
            if prev is None or dist_m < prev.dist_m:
                by_kind[lm.kind] = LandmarkHint(
                    kind=lm.kind,
                    side=side,
                    dist_m=round(dist_m, 1),
                    name=lm.name,
                    lat=lm.lat,
                    lon=lm.lon,
                )

    ranked = sorted(
        by_kind.values(),
        key=lambda lm: (-_LANDMARK_PRIORITY.get(lm.kind, 10), lm.dist_m),
    )
    return tuple(ranked[:3])


def _format_landmark_token(lm: LandmarkHint) -> str:
    label = _LANDMARK_LABELS.get(lm.kind, lm.kind)
    if lm.side == "ON":
        return label
    return f"{label} {lm.side}"


def _build_tulip_branches(
    branch_bearings: tuple[tuple[float, TrackSurfaceKind], ...],
    b_in: float,
    b_out: float,
    curr_surface: TrackSurfaceKind,
) -> tuple[TulipBranch, ...]:
    """Build relative TulipBranch objects from OSM incident bearings.

    Returns an empty tuple unless there is at least one untaken intersecting branch.
    """
    if not branch_bearings:
        return ()
    back_bearing = (b_in + 180.0) % 360.0
    candidates: list[tuple[float, float, TrackSurfaceKind]] = []
    for brg, surf in branch_bearings:
        # Exclude incoming track direction
        if abs(heading_delta_deg(back_bearing, brg)) <= 25.0:
            continue
        rel = heading_delta_deg(b_in, brg)
        candidates.append((brg, rel, surf))

    if not candidates:
        return ()

    # Match the taken outgoing branch closest to b_out within 30 deg
    best_idx: int | None = None
    best_diff = float("inf")
    for i, (brg, _rel, _surf) in enumerate(candidates):
        diff = abs(heading_delta_deg(brg, b_out))
        if diff <= 30.0 and diff < best_diff:
            best_diff = diff
            best_idx = i

    branches: list[TulipBranch] = []
    for i, (_brg, rel, surf) in enumerate(candidates):
        branches.append(
            TulipBranch(angle_deg=rel, surface_kind=surf, is_taken=(i == best_idx))
        )

    if best_idx is None:
        branches.append(
            TulipBranch(
                angle_deg=heading_delta_deg(b_in, b_out),
                surface_kind=curr_surface,
                is_taken=True,
            )
        )

    untaken_count = sum(1 for b in branches if not b.is_taken)
    if untaken_count == 0:
        return ()

    branches.sort(key=lambda b: b.angle_deg)
    return tuple(branches)


def _parse_zone_speed(name: str, default: int = 30) -> int:
    m = _SPEED_RE.search(name)
    if m:
        val = int(m.group(0))
        if 5 <= val <= 150:
            return val
    return default

def _turn_symbol_for(delta: float, threshold_deg: float = 25.0) -> tuple[str, str] | None:
    """Return (symbol_key, annotation) for |delta| >= threshold_deg, or None."""
    if abs(delta) < threshold_deg:
        return None
    if delta < -120:
        return "HAIRPIN_LEFT", "TIGHT L"
    if delta < -60:
        return "TURN_LEFT", "L"
    if delta < 0:
        return "TURN_SLIGHT_LEFT", "KEEP L"
    if delta > 120:
        return "HAIRPIN_RIGHT", "TIGHT R"
    if delta > 60:
        return "TURN_RIGHT", "R"
    return "TURN_SLIGHT_RIGHT", "KEEP R"


def classify_stage(stage: Stage, config: RoadbookConfig) -> list[RoadbookElement]:
    """Classify a stage into ordered RoadbookElements."""
    if len(stage.points) < 2:
        raise ValueError("Stage has fewer than 2 points")

    # Snap waypoints to nearest TrackPoint index (skip off-stage waypoints > 1.5 km away)
    pinned_indices: set[int] = set()
    waypoints_by_index: dict[int, list[Waypoint]] = {}
    for wp in stage.waypoints:
        best_idx = 0
        best_dist = float("inf")
        for idx, pt in enumerate(stage.points):
            d = haversine_km(wp.lat, wp.lon, pt.lat, pt.lon)
            if d < best_dist:
                best_dist = d
                best_idx = idx
        if best_dist > 1.5:
            log.debug("Skipping waypoint %r: %.2f km from stage %s", wp.name, best_dist, stage.name)
            continue
        pinned_indices.add(best_idx)
        waypoints_by_index.setdefault(best_idx, []).append(wp)

    vertex_indices = simplify_points(
        stage.points, config.simplify_tolerance_m, pinned_indices
    )
    if not vertex_indices:
        vertex_indices = [0, len(stage.points) - 1]

    elements: list[RoadbookElement] = []

    def _first_waypoint(idx: int) -> Optional[Waypoint]:
        wps = waypoints_by_index.get(idx, ())
        return wps[0] if wps else None

    def _emit_start_finish(
        idx: int, kind: ElementKind, symbol_key: str, annotations: tuple[str, ...]
    ) -> None:
        ele_wp = _first_waypoint(idx)
        pt = stage.points[idx]
        lms = _collect_tulip_landmarks(stage, idx, pt.bearing_deg)
        elements.append(
            RoadbookElement(
                kind=kind,
                cum_km=pt.cum_km,
                rel_km=0.0,
                lat=pt.lat,
                lon=pt.lon,
                symbol_key=symbol_key,
                bearing_deg=None,
                surface_kind=pt.surface_kind,
                annotations=annotations,
                waypoint=ele_wp,
                landmarks=lms,
            )
        )

    _emit_start_finish(vertex_indices[0], ElementKind.START, "DSS", ("START",))

    in_osm_speed_zone = False
    last_surface = stage.points[vertex_indices[0]].surface_kind
    last_osm_surface: str | None = None
    last_rough = False
    for i in range(1, len(vertex_indices) - 1):
        idx = vertex_indices[i]
        prev_idx = vertex_indices[i - 1]
        next_idx = vertex_indices[i + 1]
        curr = stage.points[idx]
        prev = stage.points[prev_idx]
        nxt = stage.points[next_idx]

        b_in = bearing_deg(prev.lat, prev.lon, curr.lat, curr.lon)
        b_out = bearing_deg(curr.lat, curr.lon, nxt.lat, nxt.lon)
        delta = heading_delta_deg(b_in, b_out)

        annotations: list[str] = []
        symbol_key = "STRAIGHT"
        danger = DangerLevel.NONE
        waypoint = _first_waypoint(idx)
        speed_limit_kph: int | None = None
        is_cp = False
        forced_kind: ElementKind | None = None
        tulip_branches: tuple[TulipBranch, ...] = ()

        triggers: list[str] = []

        # Resolve nearby OSM junction branches (check small local window around simplified vertex)
        branch_bearings: tuple[tuple[float, TrackSurfaceKind], ...] = ()
        if curr.osm is not None and curr.osm.branch_bearings:
            branch_bearings = curr.osm.branch_bearings
        else:
            win_start = max(0, idx - 2)
            win_end = min(len(stage.points), idx + 3)
            for j in range(win_start, win_end):
                cand = stage.points[j]
                if (
                    cand.osm is not None
                    and cand.osm.branch_bearings
                    and abs(cand.cum_km - curr.cum_km) <= 0.06
                ):
                    branch_bearings = cand.osm.branch_bearings
                    break

        if branch_bearings:
            tulip_branches = _build_tulip_branches(
                branch_bearings, b_in, b_out, curr.surface_kind
            )

        # Turn detection: strict at junctions, elastic on simple single-road bends
        if tulip_branches:
            eff_turn_thresh = config.turn_threshold_deg
            has_major_side_branch = any(
                not b.is_taken
                and b.surface_kind in (TrackSurfaceKind.ROAD, TrackSurfaceKind.TRACK)
                for b in tulip_branches
            )
            if abs(delta) >= eff_turn_thresh or has_major_side_branch:
                triggers.append("junction")
        else:
            eff_turn_thresh = max(config.turn_threshold_deg, config.simple_turn_threshold_deg)

        turn = _turn_symbol_for(delta, eff_turn_thresh)
        if turn is not None:
            symbol_key, token = turn
            annotations.append(token)
            triggers.append("turn")

        # Elevation grade across [prev, curr]
        if (
            prev.ele is not None
            and curr.ele is not None
            and curr.cum_km - prev.cum_km >= 0.05
        ):
            seg_km = curr.cum_km - prev.cum_km
            grade_pct = (curr.ele - prev.ele) / (seg_km * 1000.0) * 100.0
            if abs(grade_pct) >= config.steep_grade_pct:
                elev_token = "UP_HILL" if grade_pct > 0 else "DOWN_HILL"
                annotations.append(elev_token)
                if symbol_key == "STRAIGHT":
                    symbol_key = elev_token
                triggers.append("grade")
                if abs(grade_pct) >= 18.0:
                    danger = DangerLevel.DANGER_1

        # OSM hazards / surface notes / maxspeed DZ-FZ
        if curr.osm is not None:
            is_rough = False
            for tok in list(curr.osm.hazards) + list(curr.osm.notes):
                tok_u = tok.strip().upper()
                if not tok_u:
                    continue
                if tok_u == "ROUGH":
                    is_rough = True
                    continue
                if tok_u not in annotations:
                    annotations.append(tok_u)
                    triggers.append("osm")
            if is_rough and not last_rough and "ROUGH" not in annotations:
                annotations.append("ROUGH")
                triggers.append("osm")
            last_rough = is_rough

            surf_u = curr.osm.surface.strip().upper() if curr.osm.surface else None
            if surf_u != last_osm_surface:
                if (
                    surf_u in {"SAND", "GRAVEL", "MUD", "SOFT", "ROCK", "PEBBLESTONE"}
                    and surf_u not in annotations
                ):
                    annotations.append(surf_u)
                    triggers.append("osm")
                last_osm_surface = surf_u
            if curr.osm.maxspeed_kph is not None:
                if curr.osm.maxspeed_kph <= 50 and not in_osm_speed_zone:
                    in_osm_speed_zone = True
                    forced_kind = ElementKind.SPEED_ZONE
                    symbol_key = "DZ"
                    speed_limit_kph = curr.osm.maxspeed_kph
                    dz_tok = f"DZ {speed_limit_kph}"
                    if dz_tok not in annotations:
                        annotations.append(dz_tok)
                    triggers.append("speed_zone")
                elif curr.osm.maxspeed_kph > 50 and in_osm_speed_zone:
                    in_osm_speed_zone = False
                    forced_kind = ElementKind.SPEED_ZONE
                    symbol_key = "FZ"
                    if "FZ" not in annotations:
                        annotations.append("FZ")
                    triggers.append("speed_zone")
            elif in_osm_speed_zone:
                in_osm_speed_zone = False
                forced_kind = ElementKind.SPEED_ZONE
                symbol_key = "FZ"
                if "FZ" not in annotations:
                    annotations.append("FZ")
                triggers.append("speed_zone")

        # Only trigger OFF_TRACK on an actual transition into off-track terrain
        if curr.surface_kind != last_surface:
            if (
                curr.surface_kind == TrackSurfaceKind.OFF_TRACK
                and "OFF_TRACK" not in annotations
            ):
                annotations.append("OFF_TRACK")
                triggers.append("surface")
            last_surface = curr.surface_kind

        # Waypoint (including DZ/FZ/CP prefix semantics)
        if waypoint is not None:
            wp_upper = waypoint.name.strip().upper()
            if wp_upper.startswith("DZ"):
                forced_kind = ElementKind.SPEED_ZONE
                symbol_key = "DZ"
                speed_limit_kph = _parse_zone_speed(wp_upper, default=30)
                dz_tok = f"DZ {speed_limit_kph}"
                if dz_tok not in annotations:
                    annotations.insert(0, dz_tok)
            elif wp_upper.startswith("FZ"):
                forced_kind = ElementKind.SPEED_ZONE
                symbol_key = "FZ"
                if "FZ" not in annotations:
                    annotations.insert(0, "FZ")
            elif wp_upper.startswith("CP"):
                forced_kind = ElementKind.CP
                is_cp = True
                symbol_key = "CP"
                if "CP" not in annotations:
                    annotations.insert(0, "CP")
            elif danger == DangerLevel.DANGER_3:
                open_r, val_r = default_waypoint_radii(WaypointType.WPS)
                waypoint = Waypoint(
                    name=waypoint.name,
                    lat=waypoint.lat,
                    lon=waypoint.lon,
                    wp_type=WaypointType.WPS,
                    number=waypoint.number,
                    ele=waypoint.ele,
                    comment=waypoint.comment,
                    open_radius_m=open_r,
                    validate_radius_m=val_r,
                )
            triggers.append("waypoint")

        # Resolve directional navigation landmarks around this vertex
        tulip_landmarks = _collect_tulip_landmarks(stage, idx, b_in)
        if any(
            lm.kind in _CROSSING_LANDMARK_KINDS and lm.dist_m <= 45.0
            for lm in tulip_landmarks
        ):
            triggers.append("landmark_crossing")

        if not triggers:
            continue

        # Append concise FIM English landmark hints for the top 2 landmarks
        for lm in tulip_landmarks[:2]:
            tok = _format_landmark_token(lm)
            if tok not in annotations and lm.kind not in annotations:
                annotations.append(tok)

        if forced_kind is not None:
            kind = forced_kind
        elif waypoint is not None:
            kind = ElementKind.WAYPOINT
        elif "turn" in triggers or "junction" in triggers:
            kind = ElementKind.CURVE
        else:
            kind = ElementKind.HAZARD

        elements.append(
            RoadbookElement(
                kind=kind,
                cum_km=curr.cum_km,
                rel_km=0.0,
                lat=curr.lat,
                lon=curr.lon,
                symbol_key=symbol_key,
                bearing_deg=round(b_out) % 360,
                surface_kind=curr.surface_kind,
                danger=danger,
                waypoint=waypoint,
                speed_limit_kph=speed_limit_kph,
                is_cp=is_cp,
                annotations=tuple(annotations),
                tulip_branches=tulip_branches,
                landmarks=tulip_landmarks,
            )
        )

    _emit_start_finish(vertex_indices[-1], ElementKind.FINISH, "ASS", ("FINISH",))

    # Coalesce consecutive interior elements closer than min_event_spacing_m
    min_spacing_km = config.min_event_spacing_m / 1000.0
    coalesced: list[RoadbookElement] = []
    for el in elements:
        if el.kind in (ElementKind.START, ElementKind.FINISH):
            coalesced.append(el)
            continue
        if coalesced and coalesced[-1].kind not in (ElementKind.START, ElementKind.FINISH):
            prev = coalesced[-1]
            if el.cum_km - prev.cum_km < min_spacing_km:
                coalesced[-1] = _merge_elements(prev, el)
                continue
        coalesced.append(el)

    # Recompute rel_km
    out: list[RoadbookElement] = []
    for i, el in enumerate(coalesced):
        prev_cum = coalesced[i - 1].cum_km if i > 0 else 0.0
        rel = 0.0 if i == 0 else el.cum_km - prev_cum
        out.append(_replace(el, rel_km=rel))

    return out


def _replace(el: RoadbookElement, **kwargs) -> RoadbookElement:
    return replace(el, **kwargs)


def _merge_elements(prev: RoadbookElement, cur: RoadbookElement) -> RoadbookElement:
    # Keep higher danger; on tie prefer the element that carries a waypoint
    if cur.danger > prev.danger:
        winner, other = cur, prev
    elif cur.waypoint is not None and prev.waypoint is None:
        winner, other = cur, prev
    else:
        winner, other = prev, cur

    annotations: list[str] = []
    for tok in list(prev.annotations) + list(cur.annotations):
        if tok not in annotations:
            annotations.append(tok)

    speed_limit_kph = (
        winner.speed_limit_kph
        if winner.speed_limit_kph is not None
        else other.speed_limit_kph
    )
    tulip_branches = winner.tulip_branches or other.tulip_branches
    lm_map: dict[str, LandmarkHint] = {}
    for lm in list(winner.landmarks) + list(other.landmarks):
        prev_lm = lm_map.get(lm.kind)
        if prev_lm is None or lm.dist_m < prev_lm.dist_m:
            lm_map[lm.kind] = lm
    merged_landmarks = tuple(
        sorted(
            lm_map.values(),
            key=lambda lm: (-_LANDMARK_PRIORITY.get(lm.kind, 10), lm.dist_m),
        )[:3]
    )

    return replace(
        winner,
        cum_km=min(prev.cum_km, cur.cum_km),
        annotations=tuple(annotations),
        speed_limit_kph=speed_limit_kph,
        is_cp=prev.is_cp or cur.is_cp,
        tulip_branches=tulip_branches,
        landmarks=merged_landmarks,
        rel_km=0.0,  # recomputed by caller
    )


def _nearest_point_for_km(stage: Stage, target_km: float):
    best_pt = stage.points[0]
    best_diff = float("inf")
    for pt in stage.points:
        diff = abs(pt.cum_km - target_km)
        if diff < best_diff:
            best_diff = diff
            best_pt = pt
    return best_pt


def synthesize_rally_events(
    stage: Stage,
    elements: list[RoadbookElement],
    config: RoadbookConfig,
) -> list[RoadbookElement]:
    """Deterministically synthesize FIM waypoints & DZ/FZ speed zones when missing.

    Opt-in helper (invoked when config.auto_rally_zones is True) so raw GPX logs
    can be exercised in the simulator with waypoints, radii, and speed zones.
    """
    result = list(elements)
    if len(result) < 2 or not stage.points:
        return result

    has_waypoints = any(el.waypoint is not None for el in result)
    interior_indices = [
        i for i, el in enumerate(result)
        if el.kind not in (ElementKind.START, ElementKind.FINISH)
    ]

    if not has_waypoints and interior_indices:
        wp_sequence = [WaypointType.WPV, WaypointType.WPM, WaypointType.WPC, WaypointType.WPV]
        # Attach WPS to highest-danger interior element if any
        danger_idx: int | None = None
        best_danger = 0
        for idx in interior_indices:
            if result[idx].danger.value > best_danger:
                best_danger = result[idx].danger.value
                danger_idx = idx

        target_count = min(4, len(interior_indices))
        chosen: list[int] = []
        if target_count == 1:
            chosen = [interior_indices[0]]
        else:
            for k in range(target_count):
                pos = round(k * (len(interior_indices) - 1) / (target_count - 1))
                cand = interior_indices[pos]
                if cand not in chosen:
                    chosen.append(cand)
        if danger_idx is not None and danger_idx not in chosen:
            chosen.append(danger_idx)
        chosen.sort()

        wp_num = 1
        for slot, idx in enumerate(chosen):
            el = result[idx]
            if idx == danger_idx and best_danger > 0:
                wp_type = WaypointType.WPS
                name = f"WPS {wp_num}"
            else:
                wp_type = wp_sequence[slot % len(wp_sequence)]
                name = f"WP{wp_type.value} {wp_num}"
            open_r, val_r = default_waypoint_radii(wp_type)
            wp = Waypoint(
                name=name,
                lat=el.lat,
                lon=el.lon,
                wp_type=wp_type,
                number=str(wp_num),
                open_radius_m=open_r,
                validate_radius_m=val_r,
            )
            is_cp = el.is_cp or wp_type == WaypointType.WPC
            result[idx] = replace(el, waypoint=wp, is_cp=is_cp)
            wp_num += 1

    has_speed_zone = any(
        el.kind == ElementKind.SPEED_ZONE or el.symbol_key in ("DZ", "FZ")
        for el in result
    )
    if not has_speed_zone and stage.distance_km >= 0.4:
        dz_pt = _nearest_point_for_km(stage, stage.distance_km * 0.35)
        fz_pt = _nearest_point_for_km(stage, stage.distance_km * 0.55)
        if fz_pt.cum_km > dz_pt.cum_km + 0.05:
            dz_el = RoadbookElement(
                kind=ElementKind.SPEED_ZONE,
                cum_km=dz_pt.cum_km,
                rel_km=0.0,
                lat=dz_pt.lat,
                lon=dz_pt.lon,
                symbol_key="DZ",
                bearing_deg=round(dz_pt.bearing_deg) % 360,
                surface_kind=dz_pt.surface_kind,
                speed_limit_kph=30,
                annotations=("DZ 30", "SPEED ZONE"),
            )
            fz_el = RoadbookElement(
                kind=ElementKind.SPEED_ZONE,
                cum_km=fz_pt.cum_km,
                rel_km=0.0,
                lat=fz_pt.lat,
                lon=fz_pt.lon,
                symbol_key="FZ",
                bearing_deg=round(fz_pt.bearing_deg) % 360,
                surface_kind=fz_pt.surface_kind,
                annotations=("FZ", "END ZONE"),
            )
            result.extend([dz_el, fz_el])

    # Sort deterministically (START first, FINISH last, ties broken by cum_km)
    def _sort_key(item: tuple[int, RoadbookElement]) -> tuple[int, float, int]:
        orig_i, el = item
        rank = 0 if el.kind == ElementKind.START else (2 if el.kind == ElementKind.FINISH else 1)
        return (rank, el.cum_km, orig_i)

    sorted_els = [el for _, el in sorted(enumerate(result), key=_sort_key)]

    # Recompute rel_km
    recomputed: list[RoadbookElement] = []
    for i, el in enumerate(sorted_els):
        prev_cum = sorted_els[i - 1].cum_km if i > 0 else 0.0
        rel = 0.0 if i == 0 else max(0.0, el.cum_km - prev_cum)
        recomputed.append(replace(el, rel_km=rel))

    return recomputed

