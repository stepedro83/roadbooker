"""Digital roadbook JSON export (Layer 3 — pure, no I/O)."""

import json

from roadbooker.config import RoadbookConfig
from roadbooker.layout import format_km
from roadbooker.models import (
    RoadbookElement,
    Stage,
    default_waypoint_radii,
)
from roadbooker.render import render_tulip_svg


def _extract_speed_zones(
    stage: Stage, elements: list[RoadbookElement]
) -> list[dict]:
    """Pair DZ/FZ speed-zone elements into interval records."""
    zones: list[dict] = []
    open_zone: dict | None = None
    for idx, el in enumerate(elements):
        is_dz = (
            el.symbol_key == "DZ"
            or el.speed_limit_kph is not None
            or any(a.startswith("DZ") for a in el.annotations)
        )
        is_fz = el.symbol_key == "FZ" or "FZ" in el.annotations
        if is_dz:
            if open_zone is not None:
                open_zone["end_km"] = round(el.cum_km, 4)
                open_zone["end_tulip"] = idx
                zones.append(open_zone)
            open_zone = {
                "start_km": round(el.cum_km, 4),
                "end_km": round(stage.distance_km, 4),
                "limit_kph": el.speed_limit_kph or 30,
                "start_tulip": idx,
                "end_tulip": len(elements) - 1,
            }
        elif is_fz and open_zone is not None:
            open_zone["end_km"] = round(el.cum_km, 4)
            open_zone["end_tulip"] = idx
            zones.append(open_zone)
            open_zone = None
    if open_zone is not None:
        zones.append(open_zone)
    return zones


def _nearest_track_point(stage: Stage, target_km: float):
    best_pt = stage.points[0]
    best_diff = float("inf")
    for pt in stage.points:
        diff = abs(pt.cum_km - target_km)
        if diff < best_diff:
            best_diff = diff
            best_pt = pt
    return best_pt


def build_digital_roadbook(
    stage: Stage,
    elements: list[RoadbookElement],
    config: RoadbookConfig,
) -> dict:
    """Build a JSON-serializable digital roadbook bundle for rolling simulators."""
    n_elements = len(elements)
    short_next_flags = [
        (i + 1 < n_elements)
        and ((elements[i + 1].cum_km - elements[i].cum_km) * 1000.0 < config.short_distance_rule_m)
        for i in range(n_elements)
    ]
    short_prev_flags = [
        (i > 0)
        and ((elements[i].cum_km - elements[i - 1].cum_km) * 1000.0 < config.short_distance_rule_m)
        for i in range(n_elements)
    ]

    lats = [p.lat for p in stage.points]
    lons = [p.lon for p in stage.points]
    bounds = {
        "min_lat": min(lats),
        "min_lon": min(lons),
        "max_lat": max(lats),
        "max_lon": max(lons),
    }

    track = [
        {
            "lat": p.lat,
            "lon": p.lon,
            "ele": p.ele,
            "cum_km": round(p.cum_km, 5),
            "bearing_deg": round(p.bearing_deg, 1),
            "surface_kind": p.surface_kind.value,
        }
        for p in stage.points
    ]

    tulips: list[dict] = []
    for idx, el in enumerate(elements):
        wp_dict = None
        if el.waypoint is not None:
            def_open, def_val = default_waypoint_radii(el.waypoint.wp_type)
            wp_dict = {
                "name": el.waypoint.name,
                "number": el.waypoint.number,
                "wp_type": el.waypoint.wp_type.value,
                "lat": el.waypoint.lat,
                "lon": el.waypoint.lon,
                "open_radius_m": (
                    el.waypoint.open_radius_m
                    if el.waypoint.open_radius_m is not None
                    else def_open
                ),
                "validate_radius_m": (
                    el.waypoint.validate_radius_m
                    if el.waypoint.validate_radius_m is not None
                    else def_val
                ),
            }

        matched_pt = _nearest_track_point(stage, el.cum_km)
        matched_osm = matched_pt.osm

        tulips.append(
            {
                "index": idx,
                "marginal": config.marginal_start + idx,
                "kind": el.kind.value,
                "cum_km": round(el.cum_km, 5),
                "rel_km": round(el.rel_km, 5),
                "cum_km_display": format_km(el.cum_km),
                "rel_km_display": format_km(el.rel_km),
                "lat": el.lat,
                "lon": el.lon,
                "ele": round(matched_pt.ele, 1) if matched_pt.ele is not None else None,
                "osm_highway": matched_osm.highway if matched_osm else None,
                "osm_surface": matched_osm.surface if matched_osm else None,
                "osm_name": matched_osm.name if matched_osm else None,
                "osm_tracktype": matched_osm.tracktype if matched_osm else None,
                "bearing_deg": el.bearing_deg,
                "symbol_key": el.symbol_key,
                "surface_kind": el.surface_kind.value,
                "danger": el.danger.value,
                "is_cp": el.is_cp,
                "speed_limit_kph": el.speed_limit_kph,
                "short_next_arrow": short_next_flags[idx],
                "short_prev_highlight": short_prev_flags[idx],
                "annotations": list(el.annotations),
                "waypoint": wp_dict,
                "tulip_branches": [
                    {
                        "angle_deg": round(b.angle_deg, 1),
                        "surface_kind": b.surface_kind.value,
                        "is_taken": b.is_taken,
                    }
                    for b in el.tulip_branches
                ],
                "landmarks": [
                    {
                        "kind": lm.kind,
                        "side": lm.side,
                        "dist_m": lm.dist_m,
                        "name": lm.name,
                        "lat": lm.lat,
                        "lon": lm.lon,
                    }
                    for lm in el.landmarks
                ],
                "svg": render_tulip_svg(el, config),
            }
        )

    # Deduplicated real OSM landmarks across the whole stage for the map overlay
    _priority = {
        "FORD": 100, "BRIDGE": 95, "GATE": 92, "GRID": 90, "RAILWAY": 88,
        "FUEL": 85, "CHURCH": 80, "VILLAGE": 78, "RUINS": 75, "POWERLINE": 70,
        "TOWER": 68, "WATER": 65, "SPRING": 64, "PEAK": 62, "QUARRY": 60,
        "MONUMENT": 58, "CEMETERY": 55, "CAMP": 52, "HUT": 50, "CLIFF": 48,
        "BUILDING": 40, "FOREST": 35, "TREE": 30, "FENCE": 25,
    }
    stage_lm_map: dict[tuple[str, float, float], dict] = {}
    for el in elements:
        for lm in el.landmarks:
            if lm.lat is None or lm.lon is None:
                continue
            key = (lm.kind, round(lm.lat, 4), round(lm.lon, 4))
            stage_lm_map.setdefault(
                key,
                {
                    "kind": lm.kind,
                    "name": lm.name,
                    "lat": lm.lat,
                    "lon": lm.lon,
                    "dist_m": lm.dist_m,
                },
            )
    for pt in stage.points:
        if pt.osm is None or not pt.osm.landmarks:
            continue
        for lm in pt.osm.landmarks:
            if lm.lat is None or lm.lon is None:
                continue
            key = (lm.kind, round(lm.lat, 4), round(lm.lon, 4))
            stage_lm_map.setdefault(
                key,
                {
                    "kind": lm.kind,
                    "name": lm.name,
                    "lat": lm.lat,
                    "lon": lm.lon,
                    "dist_m": lm.dist_m,
                },
            )
    stage_landmarks = sorted(
        stage_lm_map.values(),
        key=lambda d: (-_priority.get(d["kind"], 10), d["dist_m"]),
    )[:250]

    speed_zones = _extract_speed_zones(stage, elements)

    return {
        "schema_version": "1.0",
        "stage": {
            "index": stage.index,
            "name": stage.name,
            "distance_km": round(stage.distance_km, 5),
            "distance_display": format_km(stage.distance_km),
            "ss_km": round(stage.ss_km, 5),
            "ss_display": format_km(stage.ss_km),
            "osm_available": stage.osm_available,
            "bounds": bounds,
        },
        "track": track,
        "tulips": tulips,
        "speed_zones": speed_zones,
        "stage_landmarks": stage_landmarks,
    }


def digital_roadbook_to_json(data: dict) -> str:
    """Serialize a digital roadbook dictionary to deterministic JSON."""
    return json.dumps(data, indent=2, ensure_ascii=False)
