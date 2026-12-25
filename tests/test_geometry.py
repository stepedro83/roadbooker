
import pytest

from roadbooker.errors import InputError
from roadbooker.geometry import (
    bearing_deg,
    haversine_km,
    heading_delta_deg,
    normalize_tracks,
    simplify_points,
)
from roadbooker.models import GpxData, RawPoint, TrackPoint


def _pt(lat, lon, ele=None):
    return RawPoint(lat=lat, lon=lon, ele=ele)


def test_haversine_one_degree_lat():
    d = haversine_km(45.0, 10.0, 46.0, 10.0)
    assert d == pytest.approx(111.195, rel=0.01)


def test_haversine_equal_points():
    assert haversine_km(45.0, 10.0, 45.0, 10.0) == 0.0


def test_haversine_antipodal_points_no_domain_error():
    d = haversine_km(0.0, 0.0, 0.0, 180.0)
    assert d == pytest.approx(20015.086, rel=1e-3)


def test_bearing_cardinal_directions():
    # From (0, 0): east lat increases -> north bearing 0
    assert bearing_deg(0.0, 0.0, 1.0, 0.0) == pytest.approx(0.0, abs=0.1)
    # West bearing: from (0, 0) to (0, 1) -> east bearing 90
    assert bearing_deg(0.0, 0.0, 0.0, 1.0) == pytest.approx(90.0, abs=0.1)
    # South: from (1, 0) to (0, 0)
    assert bearing_deg(1.0, 0.0, 0.0, 0.0) == pytest.approx(180.0, abs=0.1)
    # West: from (0, 0) to (0, -1)
    assert bearing_deg(0.0, 0.0, 0.0, -1.0) == pytest.approx(270.0, abs=0.1)


def test_heading_delta_wrap_around():
    assert heading_delta_deg(350.0, 10.0) == pytest.approx(20.0)
    assert heading_delta_deg(10.0, 350.0) == pytest.approx(-20.0)
    assert heading_delta_deg(0.0, 0.0) == pytest.approx(0.0)
    assert heading_delta_deg(90.0, 270.0) == pytest.approx(180.0)


def test_normalize_tracks_monotonic_and_length():
    track = (
        _pt(45.0, 10.0),
        _pt(45.0, 10.001),
        _pt(45.0, 10.002),
    )
    stages = normalize_tracks(GpxData(source_name="t", tracks=(track,), waypoints=(), routes=()))
    assert len(stages) == 1
    stage = stages[0]
    assert stage.index == 1
    assert stage.waypoints == ()
    cums = [p.cum_km for p in stage.points]
    assert cums == sorted(cums)
    assert cums[0] == 0.0
    assert cums[-1] > 0.0
    assert stage.distance_km == stage.ss_km == cums[-1]


def test_normalize_tracks_single_point_raises():
    track = (_pt(45.0, 10.0),)
    with pytest.raises(InputError):
        normalize_tracks(GpxData(source_name="t", tracks=(track,), waypoints=(), routes=()))


def test_normalize_tracks_falls_back_to_routes():
    route = (_pt(45.0, 10.0), _pt(45.001, 10.0), _pt(45.002, 10.0))
    stages = normalize_tracks(GpxData(source_name="r", tracks=(), waypoints=(), routes=(route,)))
    assert len(stages) == 1
    assert len(stages[0].points) == 3
    assert stages[0].distance_km > 0.0


def _tp(lat, lon, ele=None):
    return TrackPoint(
        lat=lat, lon=lon, ele=ele,
        cum_km=0.0, seg_km=0.0, bearing_deg=0.0, heading_delta_deg=0.0,
    )


def test_simplify_keeps_endpoints_and_pinned():
    pts = [_tp(45.0, 10.0), _tp(45.0, 10.001), _tp(45.0, 10.002), _tp(45.0, 10.003)]
    indices = simplify_points(tuple(pts), 15.0, pinned_indices={2})
    assert indices[0] == 0 and indices[-1] == 3
    assert 2 in indices


def test_simplify_drops_collinear_noise():
    # Straight line with nearly-collinear points — within 15 m tolerance
    pts = [_tp(45.0, 10.0 + i * 0.0001) for i in range(10)]  # 11.1 m apart
    indices = simplify_points(tuple(pts), 15.0)
    assert indices == [0, 9]


def test_simplify_keeps_sharp_corner():
    # L-shaped path with a sharp corner
    pts = [
        _tp(45.0, 10.0),
        _tp(45.0, 10.001),
        _tp(45.0, 10.002),
        _tp(45.001, 10.002),
        _tp(45.002, 10.002),
    ]
    indices = simplify_points(tuple(pts), 15.0)
    assert 2 in indices  # the corner is preserved
    assert indices[0] == 0 and indices[-1] == 4
