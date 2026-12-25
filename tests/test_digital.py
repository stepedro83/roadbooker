import json
import subprocess
import sys
import xml.etree.ElementTree as ET
from dataclasses import replace
from pathlib import Path

from roadbooker.analysis import classify_stage, synthesize_rally_events
from roadbooker.config import RoadbookConfig
from roadbooker.digital import build_digital_roadbook, digital_roadbook_to_json
from roadbooker.geometry import normalize_tracks
from roadbooker.models import (
    GpxData,
    OsmContext,
    RawPoint,
    TrackSurfaceKind,
    Waypoint,
    WaypointType,
    default_waypoint_radii,
)

REPO_ROOT = Path(__file__).resolve().parent.parent


def _stage_with_turn():
    coords = [
        (45.000, 10.000),
        (45.002, 10.000),
        (45.004, 10.000),
        (45.004, 10.002),
        (45.006, 10.002),
        (45.008, 10.002),
    ]
    pts = tuple(
        RawPoint(lat=lat, lon=lon, ele=100.0 + i * 2.0)
        for i, (lat, lon) in enumerate(coords)
    )
    gpx = GpxData(source_name="syn", tracks=(pts,), waypoints=(), routes=())
    return normalize_tracks(gpx)[0]


def test_default_waypoint_radii_match_fim():
    assert default_waypoint_radii(WaypointType.WPS) == (800.0, 90.0)
    assert default_waypoint_radii(WaypointType.WPM) == (800.0, 200.0)
    assert default_waypoint_radii(WaypointType.WPE) == (3000.0, 200.0)
    assert default_waypoint_radii(WaypointType.WPC) == (800.0, 300.0)


def test_tulip_branches_relative_rotation_at_junction():
    stage = _stage_with_turn()
    pts = list(stage.points)
    # Vertex 2 (45.004, 10.000): incoming heading ~0 (N), outgoing heading ~90 (E).
    # OSM branches: S (180, incoming), N (0, straight), E (90, taken right), W (270, left)
    pts[2] = replace(
        pts[2],
        osm=OsmContext(
            highway="track",
            branch_bearings=(
                (0.0, TrackSurfaceKind.TRACK),
                (90.0, TrackSurfaceKind.ROAD),
                (180.0, TrackSurfaceKind.TRACK),
                (270.0, TrackSurfaceKind.OFF_TRACK),
            ),
        ),
    )
    stage = replace(stage, points=tuple(pts), osm_available=True)
    elements = classify_stage(stage, RoadbookConfig())
    j_els = [e for e in elements if e.tulip_branches]
    assert len(j_els) == 1
    branches = j_els[0].tulip_branches
    assert len(branches) == 3  # incoming S excluded
    taken = [b for b in branches if b.is_taken]
    assert len(taken) == 1
    assert abs(taken[0].angle_deg - 90.0) < 5.0
    assert taken[0].surface_kind == TrackSurfaceKind.ROAD


def test_waypoint_dz_fz_cp_prefixes():
    stage = _stage_with_turn()
    wps = (
        Waypoint(name="DZ 30", lat=45.002, lon=10.000, wp_type=WaypointType.WPV, number="1"),
        Waypoint(name="CP 1", lat=45.004, lon=10.000, wp_type=WaypointType.WPC, number="2"),
        Waypoint(name="FZ", lat=45.004, lon=10.002, wp_type=WaypointType.WPV, number="3"),
    )
    stage = replace(stage, waypoints=wps)
    elements = classify_stage(stage, RoadbookConfig())
    symbols = [e.symbol_key for e in elements]
    assert "DZ" in symbols
    assert "CP" in symbols
    assert "FZ" in symbols
    bundle = build_digital_roadbook(stage, elements, RoadbookConfig())
    assert len(bundle["speed_zones"]) == 1
    assert bundle["speed_zones"][0]["limit_kph"] == 30


def test_synthesize_rally_events_adds_waypoints_and_speed_zone():
    stage = _stage_with_turn()
    config = RoadbookConfig(auto_rally_zones=True)
    base_elements = classify_stage(stage, config)
    synth = synthesize_rally_events(stage, base_elements, config)

    assert synth[0].kind.value == "start"
    assert synth[-1].kind.value == "finish"
    wps = [e.waypoint for e in synth if e.waypoint is not None]
    assert len(wps) >= 2
    assert all(wp.open_radius_m and wp.validate_radius_m for wp in wps)

    bundle = build_digital_roadbook(stage, synth, config)
    assert bundle["schema_version"] == "1.0"
    assert len(bundle["speed_zones"]) == 1
    assert bundle["speed_zones"][0]["limit_kph"] == 30
    assert len(bundle["tulips"]) == len(synth)
    # Every tulip has valid standalone SVG
    for tulip in bundle["tulips"]:
        ET.fromstring(tulip["svg"])

    # JSON round-trip is deterministic
    text1 = digital_roadbook_to_json(bundle)
    text2 = digital_roadbook_to_json(bundle)
    assert text1 == text2
    parsed = json.loads(text1)
    assert parsed["stage"]["bounds"]["max_lat"] > parsed["stage"]["bounds"]["min_lat"]


def test_cli_json_format_export(tmp_path):
    out = tmp_path / "out"
    res = subprocess.run(
        [
            sys.executable,
            str(REPO_ROOT / "roadbooker.py"),
            "--gpx",
            str(REPO_ROOT / "test" / "test1.gpx"),
            "--out",
            str(out),
            "--no-osm",
            "--format",
            "json",
            "--auto-rally-zones",
        ],
        capture_output=True,
        text=True,
        cwd=REPO_ROOT,
    )
    assert res.returncode == 0
    json_path = out / "roadbook.json"
    assert json_path.exists()
    data = json.loads(json_path.read_text(encoding="utf-8"))
    assert data["schema_version"] == "1.0"
    assert len(data["track"]) == 551
    assert len(data["available_stages"]) == 1
    assert len(data["tulips"]) >= 4
    assert len(data["speed_zones"]) == 1


def test_coalesced_speed_zone_and_osm_audit_fields():
    from roadbooker.analysis import _merge_elements
    from roadbooker.models import ElementKind, RoadbookElement

    stage = _stage_with_turn()
    pts = list(stage.points)
    pts[2] = replace(
        pts[2],
        osm=OsmContext(highway="residential", name="Via Bligny", maxspeed_kph=30),
    )
    stage = replace(stage, points=tuple(pts), osm_available=True)

    # Test coalescing directly preserves speed_limit_kph and is_cp
    el_curve = RoadbookElement(
        kind=ElementKind.CURVE,
        cum_km=0.20,
        rel_km=0.20,
        lat=45.002,
        lon=10.0,
        symbol_key="TURN_RIGHT",
        annotations=("R",),
    )
    el_dz = RoadbookElement(
        kind=ElementKind.SPEED_ZONE,
        cum_km=0.21,
        rel_km=0.01,
        lat=45.0021,
        lon=10.0,
        symbol_key="DZ",
        speed_limit_kph=30,
        is_cp=True,
        annotations=("DZ 30",),
    )
    merged = _merge_elements(el_curve, el_dz)
    assert merged.speed_limit_kph == 30
    assert merged.is_cp is True
    assert "DZ 30" in merged.annotations

    el_fz = RoadbookElement(
        kind=ElementKind.CURVE,
        cum_km=0.50,
        rel_km=0.30,
        lat=45.004,
        lon=10.002,
        symbol_key="TURN_LEFT",
        annotations=("L", "FZ"),
    )
    elements = [
        RoadbookElement(
            kind=ElementKind.START,
            cum_km=0.0,
            rel_km=0.0,
            lat=45.0,
            lon=10.0,
            symbol_key="DSS",
            annotations=("START",),
        ),
        merged,
        el_fz,
        RoadbookElement(
            kind=ElementKind.FINISH,
            cum_km=stage.distance_km,
            rel_km=stage.distance_km - 0.50,
            lat=45.008,
            lon=10.002,
            symbol_key="ASS",
            annotations=("FINISH",),
        ),
    ]
    bundle = build_digital_roadbook(stage, elements, RoadbookConfig())
    assert len(bundle["speed_zones"]) == 1
    assert bundle["speed_zones"][0]["limit_kph"] == 30
    assert "ele" in bundle["tulips"][0]
    assert "osm_highway" in bundle["tulips"][0]
    assert "osm_name" in bundle["tulips"][0]


def test_landmark_side_hints_and_stage_landmarks_export():
    from roadbooker.models import LandmarkHint

    stage = _stage_with_turn()
    pts = list(stage.points)
    # Vertex 2 sits at (45.004, 10.000), heading north (b_in ~0 deg)
    # Place BUILDING slightly west (left) and FOREST slightly east (right)
    pts[2] = replace(
        pts[2],
        osm=OsmContext(
            highway="track",
            landmarks=(
                LandmarkHint(kind="BUILDING", side="ON", dist_m=45.0, lat=45.004, lon=9.9994),
                LandmarkHint(kind="FOREST", side="ON", dist_m=55.0, lat=45.004, lon=10.0007),
            ),
        ),
    )
    stage = replace(stage, points=tuple(pts), osm_available=True)
    elements = classify_stage(stage, RoadbookConfig())
    turn_els = [e for e in elements if e.landmarks]
    assert turn_els
    sides = {lm.kind: lm.side for lm in turn_els[0].landmarks}
    assert sides.get("BUILDING") == "L"
    assert sides.get("FOREST") == "R"
    assert "HOUSE L" in turn_els[0].annotations
    assert "FOREST R" in turn_els[0].annotations

    bundle = build_digital_roadbook(stage, elements, RoadbookConfig())
    assert len(bundle["stage_landmarks"]) >= 2
    assert any(lm["kind"] == "BUILDING" for lm in bundle["stage_landmarks"])
    assert any(len(t["landmarks"]) >= 2 for t in bundle["tulips"])
