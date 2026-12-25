
from roadbooker.config import RoadbookConfig
from roadbooker.layout import format_km, paginate_stage
from roadbooker.models import (
    BoxRect,
    ElementKind,
    RoadbookElement,
    Stage,
)


def _element(cum_km, rel_km=0.0):
    return RoadbookElement(
        kind=ElementKind.CURVE,
        cum_km=cum_km,
        rel_km=rel_km,
        lat=45.0, lon=10.0,
        symbol_key="STRAIGHT",
    )


def _stage(n_elements, distance_km=None):
    distance = distance_km if distance_km is not None else n_elements * 0.5
    from roadbooker.models import TrackPoint, TrackSurfaceKind
    pts = tuple(
        TrackPoint(
            lat=45.0 + i * 0.001, lon=10.0, ele=None,
            cum_km=float(i) * 0.5, seg_km=0.5,
            bearing_deg=0.0, heading_delta_deg=0.0,
            surface_kind=TrackSurfaceKind.TRACK,
        )
        for i in range(n_elements)
    )
    return Stage(
        index=1, name="STAGE 1", selection=None,
        distance_km=distance, ss_km=distance,
        points=pts, waypoints=(), osm_available=False,
    )


def test_format_km():
    assert format_km(12.3) == "12,30"
    assert format_km(0.0) == "0,00"
    assert format_km(1.005) == "1,00" or format_km(1.005) == "1,01"  # float quirk tolerance
    assert format_km(861.4) == "861,40"


def test_paginate_one_element():
    stage = _stage(1)
    pages = paginate_stage(stage, [_element(0.0)], RoadbookConfig())
    assert len(pages) == 1
    assert len(pages[0].rows) == 1
    assert pages[0].page_number == 1
    assert pages[0].total_pages == 1
    assert pages[0].footer_marginal == pages[0].rows[0].marginal_number


def test_paginate_five_rows_single_page():
    stage = _stage(5)
    elements = [_element(float(i) * 0.5, rel_km=0.5) for i in range(5)]
    pages = paginate_stage(stage, elements, RoadbookConfig())
    assert len(pages) == 1
    assert len(pages[0].rows) == 5


def test_paginate_six_elements_two_pages():
    stage = _stage(6)
    elements = [_element(float(i) * 0.5, rel_km=0.5) for i in range(6)]
    pages = paginate_stage(stage, elements, RoadbookConfig())
    assert len(pages) == 2
    assert len(pages[0].rows) == 5
    assert len(pages[1].rows) == 1
    # marginal numbering continuity
    assert pages[0].rows[0].marginal_number == 1
    assert pages[0].rows[-1].marginal_number == 5
    assert pages[1].rows[0].marginal_number == 6


def test_pages_per_stage_cap():
    stage = _stage(12)
    elements = [_element(float(i) * 0.5, rel_km=0.5) for i in range(12)]
    pages = paginate_stage(stage, elements, RoadbookConfig(pages_per_stage=2))
    assert len(pages) == 2
    assert len(pages[0].rows) == 5
    assert len(pages[1].rows) == 5


def test_box_rects_within_bounds():
    stage = _stage(12)
    elements = [_element(float(i) * 0.5, rel_km=0.5) for i in range(12)]
    pages = paginate_stage(stage, elements, RoadbookConfig())
    layout = RoadbookConfig().layout
    for page in pages:
        for row in page.rows:
            for box in (row.distance_box, row.diagram_box, row.description_box):
                assert 0.0 <= box.x and box.x + box.w <= layout.page_w_mm
                assert 0.0 <= box.y and box.y + box.h <= layout.page_h_mm
            # exact coordinates for row 0
        r0 = page.rows[0]
        assert r0.distance_box == BoxRect(
            7.0, layout.margin_top_mm + layout.header_h_mm, 40.0, 32.0
        )


def test_300m_rule_within_page_and_across_page_boundary():
    # 6 elements, distances 0.2 km apart (< 300 m)
    stage = _stage(6)
    elements = [_element(float(i) * 0.2, rel_km=0.2) for i in range(6)]
    config = RoadbookConfig()
    pages = paginate_stage(stage, elements, config)
    all_rows = [row for page in pages for row in page.rows]
    # Every consecutive gap < 300 m: rows 0..4 get short_next_arrow, rows 1..5 get highlight
    for idx in range(5):
        assert all_rows[idx].short_next_arrow is True, f"row {idx} missing short_next_arrow"
    assert all_rows[5].short_next_arrow is False
    assert all_rows[0].short_prev_highlight is False
    for idx in range(1, 6):
        assert all_rows[idx].short_prev_highlight is True, f"row {idx} missing highlight"

    # Capping to 1 page still preserves short_next_arrow on row 4 (gap to truncated row 5 < 300 m)
    capped = paginate_stage(stage, elements, RoadbookConfig(pages_per_stage=1))
    assert len(capped) == 1
    assert capped[0].rows[4].short_next_arrow is True

    # gap not < 300 m (elements 1.0 km apart): no rule
    stage2 = _stage(3)
    elements2 = [_element(float(i) * 1.0, rel_km=1.0) for i in range(3)]
    pages2 = paginate_stage(stage2, elements2, config)
    row = pages2[0].rows[0]
    assert row.short_next_arrow is False
    assert pages2[0].rows[1].short_prev_highlight is False


def test_footer_carries_last_row():
    stage = _stage(6)
    elements = [_element(float(i) * 0.5, rel_km=0.5) for i in range(6)]
    pages = paginate_stage(stage, elements, RoadbookConfig())
    assert pages[0].footer_cum_display == pages[0].rows[-1].cum_km_display
    assert pages[0].footer_rel_display == pages[0].rows[-1].rel_km_display
    assert pages[0].footer_marginal == pages[0].rows[-1].marginal_number
