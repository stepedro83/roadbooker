import logging
import xml.etree.ElementTree as ET

from roadbooker.config import ColorPalette
from roadbooker.models import TrackSurfaceKind
from roadbooker.symbols import SYMBOL_REGISTRY, render_symbol


def _wrap(fragment: str) -> str:
    return f'<svg xmlns="http://www.w3.org/2000/svg">{fragment}</svg>'


def test_every_registry_key_renders_parseable():
    colors = ColorPalette()
    for key in sorted(SYMBOL_REGISTRY):
        frag = render_symbol(key, 10.0, 10.0, 12.0, TrackSurfaceKind.TRACK, colors)
        ET.fromstring(_wrap(frag))


def test_mvp_key_set_is_complete():
    expected_keys = {
        "STRAIGHT", "TURN_SLIGHT_LEFT", "TURN_SLIGHT_RIGHT",
        "TURN_LEFT", "TURN_RIGHT", "HAIRPIN_LEFT", "HAIRPIN_RIGHT",
        "DSS", "ASS", "START", "FINISH", "CP", "DZ", "FZ",
        "DANGER_1", "DANGER_2", "DANGER_3",
        "UP_HILL", "DOWN_HILL", "BUMP", "DIP", "DITCH", "BRIDGE", "FORD", "WATER_CROSSING",
    }
    assert expected_keys <= set(SYMBOL_REGISTRY)


def test_off_track_renders_dashed_stroke():
    colors = ColorPalette()
    for key in ("STRAIGHT", "TURN_SLIGHT_LEFT", "TURN_LEFT", "HAIRPIN_LEFT"):
        frag = render_symbol(key, 10.0, 10.0, 12.0, TrackSurfaceKind.OFF_TRACK, colors)
        assert "stroke-dasharray" in frag


def test_road_and_track_are_solid():
    colors = ColorPalette()
    for kind in (TrackSurfaceKind.ROAD, TrackSurfaceKind.TRACK):
        frag = render_symbol("STRAIGHT", 10.0, 10.0, 12.0, kind, colors)
        assert "stroke-dasharray" not in frag


def test_unknown_key_logs_warning_and_does_not_raise(caplog):
    colors = ColorPalette()
    with caplog.at_level(logging.WARNING):
        frag = render_symbol(
        "DEFINITELY_NOT_A_KEY", 10.0, 10.0, 12.0, TrackSurfaceKind.TRACK, colors
    )
    assert "Unknown symbol_key" in caplog.text
    ET.fromstring(_wrap(frag))


def test_danger_symbols_use_danger_color():
    colors = ColorPalette()
    for key in ("DANGER_1", "DANGER_2", "DANGER_3"):
        frag = render_symbol(key, 10.0, 10.0, 12.0, TrackSurfaceKind.TRACK, colors)
        assert colors.danger_red in frag


def test_navigation_arrows_use_track_blue():
    colors = ColorPalette()
    for key in ("STRAIGHT", "TURN_LEFT", "TURN_RIGHT", "HAIRPIN_LEFT", "HAIRPIN_RIGHT"):
        frag = render_symbol(key, 10.0, 10.0, 12.0, TrackSurfaceKind.TRACK, colors)
        assert colors.track_blue in frag


def test_slight_turn_differs_from_90_deg_turn():
    colors = ColorPalette()
    slight = render_symbol("TURN_SLIGHT_LEFT", 10.0, 10.0, 16.0, TrackSurfaceKind.TRACK, colors)
    sharp = render_symbol("TURN_LEFT", 10.0, 10.0, 16.0, TrackSurfaceKind.TRACK, colors)
    assert slight != sharp


def test_hairpin_has_nonzero_return_leg():
    colors = ColorPalette()
    frag = render_symbol("HAIRPIN_RIGHT", 50.0, 50.0, 18.0, TrackSurfaceKind.TRACK, colors)
    # Arc ends at y_top=46.85; return leg must descend to y_end=57.20
    assert "46.85 L" in frag
    assert "57.20" in frag


def test_render_tulip_draws_stem_untaken_and_taken_branches():
    from roadbooker.models import TulipBranch
    from roadbooker.symbols import render_tulip

    colors = ColorPalette()
    branches = (
        TulipBranch(angle_deg=-90.0, surface_kind=TrackSurfaceKind.OFF_TRACK, is_taken=False),
        TulipBranch(angle_deg=0.0, surface_kind=TrackSurfaceKind.ROAD, is_taken=True),
        TulipBranch(angle_deg=90.0, surface_kind=TrackSurfaceKind.TRACK, is_taken=False),
    )
    frag = render_tulip(branches, 23.5, 16.0, 18.0, TrackSurfaceKind.TRACK, colors)
    root = ET.fromstring(_wrap(frag))
    paths = root.findall("{http://www.w3.org/2000/svg}path")
    polygons = root.findall("{http://www.w3.org/2000/svg}polygon")
    circles = root.findall("{http://www.w3.org/2000/svg}circle")
    assert len(circles) == 1  # incoming dot
    assert len(paths) == 4    # incoming stem + 2 untaken + 1 taken
    assert len(polygons) == 1  # arrowhead for taken branch
    assert "stroke-dasharray" in frag  # off-track untaken branch
    assert colors.track_blue in frag


def test_render_landmarks_overlay_all_kinds_parseable():
    from roadbooker.models import LandmarkHint
    from roadbooker.symbols import render_landmark_icon, render_landmarks_overlay

    colors = ColorPalette()
    all_kinds = (
        "BUILDING", "RUINS", "CHURCH", "VILLAGE", "TREE", "FOREST",
        "FORD", "WATER", "BRIDGE", "SPRING", "POWERLINE", "TOWER",
        "RAILWAY", "GATE", "GRID", "FENCE", "PEAK", "CLIFF", "QUARRY",
        "MONUMENT", "CEMETERY", "FUEL", "CAMP", "HUT",
    )
    for kind in all_kinds:
        frag = render_landmark_icon(kind, 10.0, 10.0, colors)
        ET.fromstring(_wrap(frag))

    overlay = render_landmarks_overlay(
        (
            LandmarkHint(kind="FOREST", side="L", dist_m=40.0),
            LandmarkHint(kind="BUILDING", side="R", dist_m=30.0),
            LandmarkHint(kind="FORD", side="ON", dist_m=10.0),
        ),
        23.5,
        16.0,
        colors,
    )
    ET.fromstring(_wrap(overlay))
    assert overlay != ""
