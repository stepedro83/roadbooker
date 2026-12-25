import pytest

from roadbooker.analysis import classify_stage
from roadbooker.config import RoadbookConfig
from roadbooker.geometry import normalize_tracks
from roadbooker.models import (
    GpxData,
    RawPoint,
    Waypoint,
    WaypointType,
)


def _stage_from_coords(coords, ele=None):
    pts = [
        RawPoint(lat=lat, lon=lon, ele=ele[i] if ele else None)
        for i, (lat, lon) in enumerate(coords)
    ]
    stages = normalize_tracks(
        GpxData(source_name="t", tracks=(tuple(pts),), waypoints=(), routes=())
    )
    return stages[0]


def test_start_finish_always_emitted():
    stage = _stage_from_coords([(45.0, 10.0), (45.001, 10.0), (45.002, 10.0)])
    elements = classify_stage(stage, RoadbookConfig())
    assert elements[0].kind.value == "start"
    assert elements[0].symbol_key == "DSS"
    assert elements[0].annotations == ("START",)
    assert elements[-1].kind.value == "finish"
    assert elements[-1].symbol_key == "ASS"
    assert elements[-1].annotations == ("FINISH",)
    assert len(elements) >= 2


def test_l_turn_right():
    stage = _stage_from_coords([(45.0, 10.0), (45.001, 10.0), (45.001, 10.001)])
    elements = classify_stage(stage, RoadbookConfig())
    turn = [e for e in elements if e.symbol_key.startswith("TURN")]
    assert len(turn) == 1
    assert turn[0].symbol_key == "TURN_RIGHT"
    assert "KEEP R" not in turn[0].annotations  # 90 deg is R, not KEEP R
    assert turn[0].annotations == ("R",)
    assert turn[0].kind.value == "curve"
    assert turn[0].bearing_deg is not None


def test_hairpin_left_turn():
    # North then southwest reversal -> delta < -120
    stage = _stage_from_coords([(45.0, 10.0), (45.002, 10.0), (45.001, 9.998)])
    elements = classify_stage(stage, RoadbookConfig())
    turn = [e for e in elements if e.symbol_key.startswith("HAIRPIN")]
    assert len(turn) == 1
    assert turn[0].symbol_key == "HAIRPIN_LEFT"
    assert turn[0].annotations == ("TIGHT L",)


def test_steep_climb_triggers_up_hill_and_danger1():
    # Straight track with a corner for a vertex; 40 m ele rise over ~222 m
    stage = _stage_from_coords(
        [(45.0, 10.0), (45.002, 10.0), (45.003, 10.001)],
        ele=[100.0, 146.0, 148.0],
    )
    elements = classify_stage(stage, RoadbookConfig())
    hill = [e for e in elements if e.annotations and "UP_HILL" in e.annotations]
    assert len(hill) == 1
    assert hill[0].danger.value == 1  # >= 18% -> DANGER_1


def test_waypoint_snaps_and_attaches():
    track = [(45.0, 10.0), (45.001, 10.0), (45.002, 10.0), (45.003, 10.0), (45.004, 10.0)]
    wp = Waypoint(
        name="WPN 2", lat=45.0024, lon=10.0003,
        wp_type=WaypointType.WPN, number="2",
    )
    stage = _stage_from_coords(track)
    from dataclasses import replace
    stage_with_wp = replace(stage, waypoints=(wp,))
    elements = classify_stage(stage_with_wp, RoadbookConfig())
    wp_elements = [e for e in elements if e.waypoint is not None]
    assert len(wp_elements) == 1
    assert wp_elements[0].waypoint.name == "WPN 2"
    assert wp_elements[0].kind.value == "waypoint"


def test_waypoint_snap_at_start_attaches_to_start():
    stage = _stage_from_coords([(45.0, 10.0), (45.001, 10.0), (45.002, 10.0)])
    from dataclasses import replace
    wp = Waypoint(name="WPV 1", lat=45.0001, lon=10.0001, wp_type=WaypointType.WPV, number="1")
    stage_with_wp = replace(stage, waypoints=(wp,))
    elements = classify_stage(stage_with_wp, RoadbookConfig())
    assert elements[0].waypoint is not None
    assert elements[0].kind.value == "start"


def test_coalescing_close_events_merge():
    # Two interior vertices within min_event_spacing_m (50 m)
    # V-shaped hairpin twice: two close hairpin turns
    pts = [
        (45.0, 10.0),
        (45.001, 10.0),
        (45.001, 10.0005),
        (45.0015, 10.0005),
        (45.002, 10.0005),
        (45.003, 10.0005),
    ]
    stage = _stage_from_coords(pts)
    elements = classify_stage(stage, RoadbookConfig(min_event_spacing_m=1_000_000))
    interior = [e for e in elements if e.kind.value in ("curve", "hazard", "waypoint")]
    # All interior events collapse into at most 1
    assert len(interior) <= 1
    assert len(elements) >= 2


def test_no_elements_when_track_has_no_triggers():
    stage = _stage_from_coords([(45.0, 10.0), (45.001, 10.0), (45.002, 10.0), (45.003, 10.0)])
    elements = classify_stage(stage, RoadbookConfig())
    assert len(elements) == 2  # START + FINISH only
    assert elements[0].kind.value == "start"
    assert elements[-1].kind.value == "finish"


def test_elements_sorted_by_cum_km_and_rel_km_consistent():
    stage = _stage_from_coords([(45.0, 10.0), (45.001, 10.0), (45.001, 10.001), (45.002, 10.001)])
    elements = classify_stage(stage, RoadbookConfig())
    cums = [e.cum_km for e in elements]
    assert cums == sorted(cums)
    assert elements[0].rel_km == 0.0
    for i in range(1, len(elements)):
        assert elements[i].rel_km == pytest.approx(cums[i] - cums[i - 1], abs=1e-9)


def test_test1_gpx_deterministic():
    from pathlib import Path

    from roadbooker.geometry import normalize_tracks
    from roadbooker.gpx import parse_gpx

    data = parse_gpx(Path("test/test1.gpx"))
    stage = normalize_tracks(data)[0]
    elements1 = classify_stage(stage, RoadbookConfig())
    elements2 = classify_stage(stage, RoadbookConfig())
    assert [e.symbol_key for e in elements1] == [e.symbol_key for e in elements2]
    assert [e.cum_km for e in elements1] == [e.cum_km for e in elements2]
    assert len(elements1) >= 2
    assert len(elements1) < len(stage.points)


def test_simplified_vertex_bearings_ignore_micro_jitter():
    # Straight north -> 90 deg east turn, with a tiny 1-meter jitter point right after the corner
    pts = [
        (45.0000, 10.0000),
        (45.0020, 10.0000),
        (45.002005, 9.999995),  # tiny jitter pointing NW
        (45.0020, 10.0020),
    ]
    stage = _stage_from_coords(pts)
    elements = classify_stage(stage, RoadbookConfig(simplify_tolerance_m=15.0))
    turns = [e for e in elements if e.kind.value == "curve"]
    assert len(turns) == 1
    assert turns[0].symbol_key == "TURN_RIGHT"
    assert turns[0].bearing_deg == pytest.approx(90, abs=2)


def test_custom_turn_threshold_and_osm_notes():
    from dataclasses import replace

    from roadbooker.models import OsmContext

    stage = _stage_from_coords([(45.0, 10.0), (45.002, 10.0), (45.004, 10.0008)])
    pts = list(stage.points)
    pts[1] = replace(pts[1], osm=OsmContext(surface="sand", notes=("bump",)))
    stage = replace(stage, points=tuple(pts))
    elements = classify_stage(stage, RoadbookConfig(turn_threshold_deg=10.0))
    interior = [e for e in elements if e.kind.value not in ("start", "finish")]
    assert len(interior) == 1
    assert "BUMP" in interior[0].annotations
    assert "SAND" in interior[0].annotations


def test_gentle_non_junction_bend_suppressed_but_junction_and_sharp_kept():
    from dataclasses import replace

    from roadbooker.models import OsmContext, TrackSurfaceKind

    # Gentle ~40 deg bend going north -> northeast (no junction)
    gentle_coords = [(45.000, 10.000), (45.002, 10.000), (45.004, 10.0023)]
    stage_plain = _stage_from_coords(gentle_coords)
    els_plain = classify_stage(stage_plain, RoadbookConfig())
    assert len(els_plain) == 2  # START + FINISH only (gentle bend suppressed)

    # Same gentle ~40 deg bend WITH an OSM junction -> emitted!
    pts = list(stage_plain.points)
    pts[1] = replace(
        pts[1],
        osm=OsmContext(
            highway="track",
            branch_bearings=(
                (0.0, TrackSurfaceKind.TRACK),
                (40.0, TrackSurfaceKind.TRACK),
                (180.0, TrackSurfaceKind.TRACK),
            ),
        ),
    )
    stage_jct = replace(stage_plain, points=tuple(pts), osm_available=True)
    els_jct = classify_stage(stage_jct, RoadbookConfig())
    assert len(els_jct) == 3
    assert els_jct[1].tulip_branches

    # Sharp 90 deg bend without a junction -> still emitted!
    stage_sharp = _stage_from_coords([(45.000, 10.000), (45.002, 10.000), (45.002, 10.002)])
    els_sharp = classify_stage(stage_sharp, RoadbookConfig())
    assert len(els_sharp) == 3
    assert els_sharp[1].symbol_key == "TURN_RIGHT"
