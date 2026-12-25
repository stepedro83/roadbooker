from datetime import datetime
from pathlib import Path

import pytest

from roadbooker.errors import InputError
from roadbooker.gpx import parse_gpx, parse_gpx_string
from roadbooker.models import WaypointType

VALID_XML = """<?xml version="1.0" encoding="UTF-8"?>
<gpx version="1.0" creator="test" xmlns="http://www.topografix.com/GPX/1/0">
  <wpt lat="45.5" lon="10.2">
    <name>WPV 12</name>
    <ele>100.0</ele>
    <desc>hello</desc>
  </wpt>
  <trk>
    <name>test-track</name>
    <trkseg>
      <trkpt lat="45.0" lon="10.0">
        <ele>100.0</ele>
        <speed>3.8</speed>
        <course>30.8</course>
        <time>2008-11-12T12:21:34Z</time>
      </trkpt>
      <trkpt lat="45.001" lon="10.001">
        <ele>101.0</ele>
      </trkpt>
      <trkpt lat="91.0" lon="10.001">
        <ele>102.0</ele>
      </trkpt>
    </trkseg>
  </trk>
</gpx>
"""


def test_parse_valid_synthetic():
    data = parse_gpx_string(VALID_XML, "synthetic")
    assert data.source_name == "synthetic"
    assert len(data.tracks) == 1
    # One point out-of-range (lat=91.0) is skipped leniently
    assert len(data.tracks[0]) == 2
    assert data.waypoints[0].wp_type == WaypointType.WPV
    assert data.waypoints[0].number == "1"
    assert data.waypoints[0].ele == 100.0
    assert data.tracks[0][0].speed_mps == pytest.approx(3.8)
    assert data.tracks[0][0].course_deg == pytest.approx(30.8)
    assert isinstance(data.tracks[0][0].time, datetime)


def test_parse_missing_file():
    with pytest.raises(FileNotFoundError):
        parse_gpx("/nonexistent/test.gpx")


def test_parse_malformed_xml():
    with pytest.raises(InputError):
        parse_gpx_string("not xml at all", "bad")


def test_parse_empty_track():
    xml = """<?xml version="1.0"?>
<gpx version="1.0" creator="test" xmlns="http://www.topografix.com/GPX/1/0">
  <trk>
    <name>empty</name>
    <trkseg></trkseg>
  </trk>
</gpx>"""
    with pytest.raises(InputError):
        parse_gpx_string(xml, "empty")


def test_parse_test1_gpx():
    data = parse_gpx(Path("test/test1.gpx"))
    assert data.source_name == "test/test1.gpx"
    assert len(data.tracks) == 1
    assert len(data.tracks[0]) == 551
    assert len(data.waypoints) == 0


def test_parse_skips_nan_coordinates():
    xml = """<?xml version="1.0"?>
<gpx version="1.0" creator="test" xmlns="http://www.topografix.com/GPX/1/0">
  <trk><trkseg>
    <trkpt lat="45.0" lon="10.0"/>
    <trkpt lat="NaN" lon="10.001"/>
    <trkpt lat="45.002" lon="10.002"/>
  </trkseg></trk>
</gpx>"""
    data = parse_gpx_string(xml, "nan")
    assert len(data.tracks) == 1
    assert len(data.tracks[0]) == 2


def test_parse_route_fallback_end_to_end():
    from roadbooker.geometry import normalize_tracks

    xml = """<?xml version="1.0"?>
<gpx version="1.0" creator="test" xmlns="http://www.topografix.com/GPX/1/0">
  <rte>
    <rtept lat="45.0" lon="10.0"/>
    <rtept lat="45.001" lon="10.0"/>
    <rtept lat="45.002" lon="10.001"/>
  </rte>
</gpx>"""
    data = parse_gpx_string(xml, "route")
    assert data.tracks == ()
    assert len(data.routes) == 1
    stages = normalize_tracks(data)
    assert len(stages) == 1
    assert len(stages[0].points) == 3
