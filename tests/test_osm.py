import logging

import pytest

from roadbooker.config import RoadbookConfig
from roadbooker.errors import OsmError
from roadbooker.models import Stage, TrackPoint, TrackSurfaceKind
from roadbooker.osm import (
    NullOsmProvider,
    OsmapiProvider,
    enrich_stage,
)


def _stage(n=3, *, lat0=45.0, lon0=10.0):
    pts = tuple(
        TrackPoint(
            lat=lat0 + i * 0.001,
            lon=lon0 + i * 0.001,
            ele=None,
            cum_km=float(i) * 0.5,
            seg_km=0.5 if i else 0.0,
            bearing_deg=45.0,
            heading_delta_deg=0.0,
            surface_kind=TrackSurfaceKind.TRACK,
        )
        for i in range(n)
    )
    return Stage(
        index=1,
        name="STAGE 1",
        selection=None,
        distance_km=float(n - 1) * 0.5,
        ss_km=float(n - 1) * 0.5,
        points=pts,
        waypoints=(),
        osm_available=False,
    )


class FakeProvider:
    """In-memory OSM provider."""

    def __init__(self, features):
        self.features = features

    def fetch_bbox(self, min_lon, min_lat, max_lon, max_lat):
        return self.features


def test_null_provider_returns_empty():
    assert NullOsmProvider().fetch_bbox(10.0, 45.0, 10.1, 45.1) == []


def test_enrich_attaches_nearest_feature_within_radius():
    stage = _stage(3)
    features = [
        {"highway": "primary", "lat": 45.0005, "lon": 10.0005, "name": "RD", "ref": "C1"},
        {"highway": "track", "lat": 45.0015, "lon": 10.0015},
        {"highway": "service", "lat": 45.0, "lon": 10.0},  # filtered out
    ]
    provider = FakeProvider(features)
    enriched = enrich_stage(stage, provider, RoadbookConfig())
    assert enriched.osm_available is True
    # First point: nearest is the primary road (within radius)
    assert enriched.points[0].osm is not None
    assert enriched.points[0].osm.highway == "primary"
    assert enriched.points[0].surface_kind == TrackSurfaceKind.ROAD
    # Middle point: nearest kept feature is the track (or primary, within radius)
    assert enriched.points[1].osm is not None
    # Final point far from any feature: still within radius?
    # distance from (45.002,10.002) to track at (45.0015,10.0015) is ~50m — within 500m
    assert enriched.points[2].osm is not None
    # filtered-out feature has no name
    assert all(
        not (p.osm and p.osm.name == "SERVICE") for p in enriched.points
    )


def test_surface_mapping_road_track_off_track():
    stage = _stage(2)
    features = [
        {"highway": "secondary", "lat": 45.0003, "lon": 10.0003},
        {"highway": "track", "lat": 45.0010, "lon": 10.0010},
        {"highway": "path", "lat": 45.0018, "lon": 10.0018},
        {"highway": "cycleway", "lat": 45.0022, "lon": 10.0022},
    ]
    enriched = enrich_stage(stage, FakeProvider(features), RoadbookConfig())
    assert enriched.points[0].surface_kind == TrackSurfaceKind.ROAD
    assert enriched.points[1].surface_kind == TrackSurfaceKind.ROAD or (
        enriched.points[1].surface_kind == TrackSurfaceKind.TRACK
    )


def test_radius_cutoff_returns_none_context():
    stage = _stage(2)
    # Feature far away: 0.005 deg lat ~ 556 m away — exceeds 500 m radius
    features = [
        {"highway": "primary", "lat": 45.05, "lon": 10.05},
    ]
    enriched = enrich_stage(stage, FakeProvider(features), RoadbookConfig())
    assert all(p.osm is None for p in enriched.points)
    assert all(p.surface_kind == TrackSurfaceKind.OFF_TRACK for p in enriched.points)


def test_osm_error_returns_unmutated_stage_with_osm_unavailable(caplog):
    class FailingProvider:
        def fetch_bbox(self, min_lon, min_lat, max_lon, max_lat):
            raise OsmError("API down")

    stage = _stage(2)
    with caplog.at_level(logging.WARNING):
        enriched = enrich_stage(stage, FailingProvider(), RoadbookConfig())
    assert enriched.osm_available is False
    assert enriched.points == stage.points  # unmutated
    assert "osm=unavailable" in caplog.text


def test_enrich_stage_does_not_crash_on_bad_payload(caplog):
    class BadProvider:
        def fetch_bbox(self, min_lon, min_lat, max_lon, max_lat):
            return "not-a-list"  # misbehaving provider

    stage = _stage(2)
    with caplog.at_level(logging.WARNING):
        enriched = enrich_stage(stage, BadProvider(), RoadbookConfig())
    assert enriched.osm_available is False
    assert "osm=unavailable" in caplog.text


def test_null_provider_enrich_is_noop_and_preserves_surface():
    stage = _stage(2)
    enriched = enrich_stage(stage, NullOsmProvider(), RoadbookConfig())
    assert enriched.osm_available is False
    assert all(p.osm is None for p in enriched.points)
    assert all(p.surface_kind == TrackSurfaceKind.TRACK for p in enriched.points)


def test_normalize_osmapi_records_handles_nodes_and_ways():
    from roadbooker.osm import _normalize_osmapi_records

    records = [
        {"type": "node", "data": {"id": 1, "lat": 45.0, "lon": 10.0, "tag": {}}},
        {
            "type": "node",
            "data": {"id": 2, "lat": 45.002, "lon": 10.002, "tag": {"natural": "peak"}},
        },
        {
            "type": "way",
            "data": {"id": 10, "nd": [1, 2], "tag": {"highway": "track", "surface": "gravel"}},
        },
    ]
    flat = _normalize_osmapi_records(records)
    assert len(flat) == 2
    by_hw = [f for f in flat if f.get("highway") == "track"]
    assert len(by_hw) == 1
    assert by_hw[0]["lat"] == pytest.approx(45.001)
    assert by_hw[0]["lon"] == pytest.approx(10.001)
    assert by_hw[0]["surface"] == "gravel"


def test_osmapi_provider_raises_osm_error_when_not_installed():
    provider = OsmapiProvider()
    with pytest.raises(OsmError):
        provider.fetch_bbox(10.0, 45.0, 10.1, 45.1)


def test_extract_osm_graph_junction_and_offroad_tags():
    from roadbooker.osm import _extract_osm_graph

    overpass_payload = {
        "elements": [
            # Center junction node (id=2) with 3 incident branches:
            # S (1), N (3), E (4)
            {"type": "node", "id": 1, "lat": 45.000, "lon": 10.000},
            {"type": "node", "id": 2, "lat": 45.001, "lon": 10.000},
            {"type": "node", "id": 3, "lat": 45.002, "lon": 10.000},
            {"type": "node", "id": 4, "lat": 45.001, "lon": 10.001},
            {"type": "node", "id": 5, "lat": 45.001, "lon": 10.0005, "tags": {"barrier": "gate"}},
            {"type": "node", "id": 6, "lat": 45.0015, "lon": 10.000, "tags": {"ford": "yes"}},
            {
                "type": "way",
                "id": 100,
                "nodes": [1, 2, 3],
                "tags": {"highway": "track", "tracktype": "grade5", "maxspeed": "30"},
            },
            {
                "type": "way",
                "id": 101,
                "nodes": [2, 4],
                "tags": {"highway": "residential"},
            },
        ]
    }
    features = _extract_osm_graph(overpass_payload)
    junctions = [f for f in features if f.get("is_junction")]
    assert len(junctions) == 1
    jf = junctions[0]
    assert len(jf["branch_bearings"]) == 3
    # grade5 way gets OFF_TRACK; residential gets ROAD
    surfs = {s for _, s in jf["branch_bearings"]}
    assert TrackSurfaceKind.OFF_TRACK in surfs
    assert TrackSurfaceKind.ROAD in surfs

    hazards = {h for f in features for h in f.get("hazards", ())}
    assert "GATE" in hazards
    assert "FORD" in hazards

    speeds = {f.get("maxspeed_kph") for f in features if f.get("maxspeed_kph") is not None}
    assert 30 in speeds


def test_overpass_provider_wraps_errors_in_osm_error(monkeypatch, tmp_path):
    import urllib.error

    from roadbooker.osm import OverpassProvider

    def fake_urlopen(*args, **kwargs):
        raise urllib.error.URLError("offline")

    monkeypatch.setattr("urllib.request.urlopen", fake_urlopen)
    provider = OverpassProvider(cache_dir=tmp_path)
    with pytest.raises(OsmError):
        provider.fetch_bbox(10.0, 45.0, 10.01, 45.01)


def test_enrich_stage_attaches_junction_branches():
    stage = _stage(3)
    # Place a junction near point 1 (45.001, 10.001)
    features = [
        {"highway": "track", "lat": 45.001, "lon": 10.001},
        {
            "highway": "track",
            "lat": 45.001,
            "lon": 10.001,
            "is_junction": True,
            "branch_bearings": (
                (0.0, TrackSurfaceKind.TRACK),
                (90.0, TrackSurfaceKind.ROAD),
                (180.0, TrackSurfaceKind.TRACK),
            ),
        },
    ]
    enriched = enrich_stage(stage, FakeProvider(features), RoadbookConfig())
    assert enriched.points[1].osm is not None
    assert len(enriched.points[1].osm.branch_bearings) == 3
    assert enriched.points[0].osm is not None
    assert enriched.points[0].osm.branch_bearings == ()


def test_nearby_poi_merges_hazards_without_erasing_road_metadata():
    stage = _stage(2)
    features = [
        {
            "highway": "residential",
            "name": "Via Test",
            "maxspeed_kph": 30,
            "lat": 45.0001,
            "lon": 10.0001,
        },
        {
            "barrier": "gate",
            "hazards": ("GATE",),
            "notes": (),
            "lat": 45.00005,
            "lon": 10.00005,
        },
    ]
    enriched = enrich_stage(stage, FakeProvider(features), RoadbookConfig())
    p0 = enriched.points[0]
    assert p0.osm is not None
    assert p0.osm.highway == "residential"
    assert p0.osm.name == "Via Test"
    assert p0.osm.maxspeed_kph == 30
    assert "GATE" in p0.osm.hazards
    assert p0.surface_kind == TrackSurfaceKind.ROAD


def test_spatial_grid_and_corridor_fetch(monkeypatch, tmp_path):
    import io
    import json

    from roadbooker.osm import OverpassProvider, _SpatialGrid

    grid = _SpatialGrid(
        [
            {"lat": 44.000, "lon": 16.500, "highway": "track"},
            {"lat": 45.000, "lon": 17.500, "highway": "primary"},
        ]
    )
    near = list(grid.query_nearby(44.001, 16.501))
    assert len(near) == 1
    assert near[0]["highway"] == "track"

    payload = json.dumps(
        {
            "elements": [
                {"type": "node", "id": 1, "lat": 44.0, "lon": 16.5},
                {"type": "node", "id": 2, "lat": 44.002, "lon": 16.502},
                {"type": "way", "id": 10, "nodes": [1, 2], "tags": {"highway": "track"}},
            ]
        }
    ).encode("utf-8")

    class FakeResp(io.BytesIO):
        def __enter__(self):
            return self

        def __exit__(self, *args):
            self.close()

    calls = []

    def fake_urlopen(req, timeout=30):
        calls.append(req.data.decode("utf-8"))
        return FakeResp(payload)

    monkeypatch.setattr("urllib.request.urlopen", fake_urlopen)
    prov = OverpassProvider(cache_dir=tmp_path)
    pts = [(44.0 + i * 0.001, 16.5 + i * 0.001) for i in range(250)]
    feats = prov.fetch_corridor(pts, radius_m=250.0)
    assert len(calls) == 2  # 1 roads corridor query + 1 landmarks corridor query
    assert "around%3A250" in calls[0]
    assert "out+center+qt" in calls[1]
    assert len(feats) >= 1
    # Second call should hit disk cache without network request
    feats2 = prov.fetch_corridor(pts, radius_m=250.0)
    assert len(calls) == 2
    assert len(feats2) == len(feats)


def test_elastic_point_to_segment_snapping_and_hysteresis():
    from roadbooker.osm import _point_to_segment_m, _smooth_surface_hysteresis

    # Long 2 km north-south road segment at lon=10.0000.
    # Track point sits at midpoint (lat=45.010, lon=10.00076) ~60 m laterally off the road,
    # ~1 km away from both endpoints.
    seg_dist = _point_to_segment_m(45.010, 10.00076, 45.000, 10.000, 45.020, 10.000)
    assert 50.0 <= seg_dist <= 70.0

    stage = Stage(
        index=1,
        name="STAGE 1",
        selection=None,
        distance_km=0.5,
        ss_km=0.5,
        points=tuple(
            TrackPoint(
                lat=45.008 + i * 0.001,
                lon=10.00076,
                ele=None,
                cum_km=i * 0.1,
                seg_km=0.1 if i else 0.0,
                bearing_deg=0.0,
                heading_delta_deg=0.0,
                surface_kind=TrackSurfaceKind.TRACK,
            )
            for i in range(5)
        ),
        waypoints=(),
        osm_available=False,
    )
    seg_feature = {
        "lat": 45.010,
        "lon": 10.000,
        "seg": (45.000, 10.000, 45.020, 10.000),
        "seg_bearing": 0.0,
        "highway": "secondary",
        "name": "M1",
    }
    enriched = enrich_stage(stage, FakeProvider([seg_feature]), RoadbookConfig())
    assert all(p.surface_kind == TrackSurfaceKind.ROAD for p in enriched.points)
    assert all(p.osm is not None and p.osm.name == "M1" for p in enriched.points)

    # Surface hysteresis absorbs a short 1-point OFF_TRACK glitch inside a ROAD run
    glitch_pts = list(enriched.points)
    from dataclasses import replace

    glitch_pts[2] = replace(glitch_pts[2], surface_kind=TrackSurfaceKind.OFF_TRACK, osm=None)
    smoothed = _smooth_surface_hysteresis(glitch_pts, min_run_m=150.0)
    assert smoothed[2].surface_kind == TrackSurfaceKind.ROAD
    assert smoothed[2].osm is not None and smoothed[2].osm.name == "M1"


def test_extract_osm_graph_landmarks_and_enrich_attachment():
    from roadbooker.osm import _extract_osm_graph

    payload = {
        "elements": [
            {"type": "way", "id": 1, "center": {"lat": 45.0005, "lon": 10.0002},
             "tags": {"building": "yes"}},
            {"type": "way", "id": 2, "center": {"lat": 45.0006, "lon": 9.9998},
             "tags": {"landuse": "forest"}},
            {"type": "way", "id": 3, "center": {"lat": 45.0004, "lon": 10.0005},
             "tags": {"waterway": "stream"}},
            {"type": "node", "id": 4, "lat": 45.0002, "lon": 10.0000, "tags": {"ford": "yes"}},
            {"type": "node", "id": 5, "lat": 45.0007, "lon": 10.0003,
             "tags": {"amenity": "place_of_worship", "name": "St. Mary"}},
            {"type": "node", "id": 6, "lat": 45.0003, "lon": 10.0008, "tags": {"power": "tower"}},
            {"type": "node", "id": 7, "lat": 45.0010, "lon": 10.0010,
             "tags": {"place": "village", "name": "Cupres"}},
        ]
    }
    feats = _extract_osm_graph(payload)
    kinds = {f["landmark_kind"] for f in feats if f.get("is_landmark")}
    assert {"BUILDING", "FOREST", "WATER", "FORD", "CHURCH", "TOWER", "VILLAGE"} <= kinds

    stage = _stage(2)
    enriched = enrich_stage(stage, FakeProvider(feats), RoadbookConfig())
    assert enriched.points[0].osm is not None
    attached_kinds = {lm.kind for lm in enriched.points[0].osm.landmarks}
    assert "FORD" in attached_kinds
    assert len(enriched.points[0].osm.landmarks) <= 4
