import xml.etree.ElementTree as ET

from roadbooker.config import RoadbookConfig
from roadbooker.layout import paginate_stage
from roadbooker.models import (
    ElementKind,
    RoadbookElement,
    Stage,
    TrackPoint,
    TrackSurfaceKind,
    Waypoint,
    WaypointType,
)
from roadbooker.render import render_page


def _make_stage(n=6):
    pts = tuple(
        TrackPoint(
            lat=45.0 + i * 0.001, lon=10.0, ele=None,
            cum_km=float(i) * 0.5, seg_km=0.5,
            bearing_deg=0.0, heading_delta_deg=0.0,
            surface_kind=TrackSurfaceKind.TRACK,
        )
        for i in range(n)
    )
    return Stage(
        index=1, name="STAGE 1", selection=None,
        distance_km=float(n - 1) * 0.5, ss_km=float(n - 1) * 0.5,
        points=pts, waypoints=(), osm_available=False,
    )


def _elements():
    return [
        RoadbookElement(
            kind=ElementKind.START, cum_km=0.0, rel_km=0.0, lat=45.0, lon=10.0,
            symbol_key="DSS", annotations=("START",),
        ),
        RoadbookElement(
            kind=ElementKind.CURVE, cum_km=1.0, rel_km=1.0, lat=45.002, lon=10.0,
            symbol_key="TURN_RIGHT", bearing_deg=90, annotations=("R",),
        ),
        RoadbookElement(
            kind=ElementKind.WAYPOINT, cum_km=2.0, rel_km=1.0, lat=45.004, lon=10.0,
            symbol_key="STRAIGHT", bearing_deg=45,
            waypoint=Waypoint(
                name="WPV 1", lat=45.004, lon=10.0,
                wp_type=WaypointType.WPV, number="1",
            ),
            annotations=("V",),
        ),
        RoadbookElement(
            kind=ElementKind.FINISH, cum_km=2.5, rel_km=0.5, lat=45.0045, lon=10.0,
            symbol_key="ASS", annotations=("FINISH",),
        ),
    ]


def _page(config=None):
    config = config or RoadbookConfig()
    stage = _make_stage()
    pages = paginate_stage(stage, _elements(), config)
    return pages[0], config


def test_render_valid_xml_and_viewbox():
    page, config = _page()
    svg = render_page(page, config)
    root = ET.fromstring(svg)
    assert root.tag == "{http://www.w3.org/2000/svg}svg"
    assert root.get("viewBox") == "0 0 148 210"
    assert root.get("width") == "148mm"
    assert root.get("height") == "210mm"


def test_render_is_deterministic():
    page, config = _page()
    assert render_page(page, config) == render_page(page, config)


def test_header_contains_page_number_and_stage_name():
    page, config = _page()
    svg = render_page(page, config)
    assert "STAGE 1" in svg
    assert "SS :" in svg


def test_waypoint_badge_rendered_with_letter():
    page, config = _page()
    svg = render_page(page, config)
    assert ">V</text>" in svg  # WPV letter V



def test_danger3_renders_red_frame_and_triple_exclamation():
    from roadbooker.models import DangerLevel
    stage = _make_stage(3)
    elements = [
        RoadbookElement(
            kind=ElementKind.START, cum_km=0.0, rel_km=0.0, lat=45.0, lon=10.0,
            symbol_key="DSS", annotations=("START",),
        ),
        RoadbookElement(
            kind=ElementKind.HAZARD, cum_km=1.0, rel_km=1.0, lat=45.002, lon=10.0,
            symbol_key="DANGER_3", bearing_deg=180,
            danger=DangerLevel.DANGER_3, annotations=("!!!",),
        ),
        RoadbookElement(
            kind=ElementKind.FINISH, cum_km=2.0, rel_km=1.0, lat=45.004, lon=10.0,
            symbol_key="ASS", annotations=("FINISH",),
        ),
    ]
    pages = paginate_stage(stage, elements, RoadbookConfig())
    svg = render_page(pages[0], RoadbookConfig())
    assert "#D40000" in svg  # red danger frame
    assert "!!!" in svg


def test_escapes_special_characters_in_text():
    stage = _make_stage(2)
    elements = [
        RoadbookElement(
            kind=ElementKind.START, cum_km=0.0, rel_km=0.0, lat=45.0, lon=10.0,
            symbol_key="DSS", annotations=('R & <L> "ROCK"',),
        ),
        RoadbookElement(
            kind=ElementKind.FINISH, cum_km=1.0, rel_km=1.0, lat=45.001, lon=10.0,
            symbol_key="ASS", annotations=("FINISH",),
        ),
    ]
    config = RoadbookConfig()
    pages = paginate_stage(stage, elements, config)
    svg = render_page(pages[0], config)
    ET.fromstring(svg)  # must be valid XML
    assert "&amp;" in svg
    assert "&lt;L&gt;" in svg


def test_short_prev_highlight_and_visible_short_next_arrow():
    stage = _make_stage(4)
    elements = [
        RoadbookElement(
            kind=ElementKind.START, cum_km=0.0, rel_km=0.0, lat=45.0, lon=10.0,
            symbol_key="DSS", annotations=("START",),
        ),
        RoadbookElement(
            kind=ElementKind.CURVE, cum_km=0.10, rel_km=0.10, lat=45.001, lon=10.0,
            symbol_key="TURN_RIGHT", bearing_deg=90, annotations=("R",),
        ),
    ]
    config = RoadbookConfig()
    pages = paginate_stage(stage, elements, config)
    svg = render_page(pages[0], config)
    assert config.colors.short_green_bg in svg
    # Arrow uses high-contrast speed_green, not background short_green_bg
    assert f'stroke="{config.colors.speed_green}"' in svg


def test_description_text_stays_inside_row_box():
    stage = _make_stage(3)
    elements = [
        RoadbookElement(
            kind=ElementKind.START, cum_km=0.0, rel_km=0.0, lat=45.0, lon=10.0,
            symbol_key="DSS", annotations=("START",),
        ),
        RoadbookElement(
            kind=ElementKind.CURVE, cum_km=1.0, rel_km=1.0, lat=45.002, lon=10.0,
            symbol_key="TURN_RIGHT", bearing_deg=90,
            annotations=("TIGHT R", "DOWN_HILL", "SAND"),
        ),
        RoadbookElement(
            kind=ElementKind.FINISH, cum_km=2.0, rel_km=1.0, lat=45.004, lon=10.0,
            symbol_key="ASS", annotations=("FINISH",),
        ),
    ]
    config = RoadbookConfig()
    pages = paginate_stage(stage, elements, config)
    svg = render_page(pages[0], config)
    root = ET.fromstring(svg)
    ns = {"svg": "http://www.w3.org/2000/svg"}
    row2 = root.find(".//svg:g[@id='row-2']", ns)
    assert row2 is not None
    row2_box = pages[0].rows[1].description_box
    for text_el in row2.findall("svg:text", ns):
        x = float(text_el.attrib["x"])
        y = float(text_el.attrib["y"])
        if x >= row2_box.x:
            assert row2_box.y <= y <= row2_box.y + row2_box.h


def test_danger3_frame_drawn_on_top_of_row_boxes():
    from roadbooker.models import DangerLevel

    stage = _make_stage(2)
    elements = [
        RoadbookElement(
            kind=ElementKind.HAZARD, cum_km=0.0, rel_km=0.0, lat=45.0, lon=10.0,
            symbol_key="DANGER_3", bearing_deg=180, danger=DangerLevel.DANGER_3,
        ),
        RoadbookElement(
            kind=ElementKind.FINISH, cum_km=1.0, rel_km=1.0, lat=45.001, lon=10.0,
            symbol_key="ASS", annotations=("FINISH",),
        ),
    ]
    config = RoadbookConfig()
    pages = paginate_stage(stage, elements, config)
    svg = render_page(pages[0], config)
    root = ET.fromstring(svg)
    ns = {"svg": "http://www.w3.org/2000/svg"}
    row1 = root.find(".//svg:g[@id='row-1']", ns)
    assert row1 is not None
    assert row1[-1].tag == "{http://www.w3.org/2000/svg}rect"
    assert row1[-1].attrib["stroke"] == config.colors.danger_red
