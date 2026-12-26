"""SVG rendering of roadbook pages. Stdlib only."""

import logging
from xml.sax.saxutils import escape

from roadbooker.config import RoadbookConfig
from roadbooker.errors import RenderError
from roadbooker.models import RoadbookElement, RoadbookPage, RoadbookRow, WaypointType
from roadbooker.symbols import render_landmarks_overlay, render_symbol, render_tulip

log = logging.getLogger(__name__)

FONT = "Arial, Helvetica, sans-serif"

# Waypoint badge colors (FIA 2022, high-sunlight royal blue)
_WAYPOINT_COLORS = {
    WaypointType.WPN: {"text": "#003EB3", "bg": "#FFFFFF", "dist_bg": "#FCE4EC", "letter": "N"},
    WaypointType.WPV: {"text": "#000000", "bg": "#00BCD4", "dist_bg": "#DCEBFF", "letter": "V"},
    WaypointType.WPE: {"text": "#FFFFFF", "bg": "#003EB3", "dist_bg": "#FFFFFF", "letter": "E"},
    WaypointType.WPS: {"text": "#FFFFFF", "bg": "#D40000", "dist_bg": "#FFD6D6", "letter": "S"},
    WaypointType.WPM: {"text": "#000000", "bg": "#00BCD4", "dist_bg": "#DCEBFF", "letter": "M"},
    WaypointType.WPC: {"text": "#000000", "bg": "#FFF176", "dist_bg": "#FFF9C4", "letter": "C"},
}


def _esc(value) -> str:
    return escape(str(value))


def _text(x, y, size, weight, color, content, anchor="start"):
    anchor_attr = f' text-anchor="{anchor}"' if anchor != "start" else ""
    return (f'<text x="{x:.1f}" y="{y:.1f}" font-family="{FONT}" '
            f'font-size="{size:.1f}" font-weight="{weight}" fill="{color}"{anchor_attr}>'
            f'{_esc(content)}</text>')


def _centered_text(x, y, size, weight, color, content):
    return (f'<text x="{x:.1f}" y="{y:.1f}" text-anchor="middle" '
            f'dominant-baseline="central" font-family="{FONT}" font-size="{size:.1f}" '
            f'font-weight="{weight}" fill="{color}">{_esc(content)}</text>')


def _format_note(token: str) -> str:
    """Clean machine underscores for rider readability."""
    cleaned = token.replace("UP_HILL", "UPHILL").replace("DOWN_HILL", "DOWNHILL")
    return " ".join(cleaned.replace("_", " ").split())


def render_tulip_svg(element: RoadbookElement, config: RoadbookConfig) -> str:
    """Render a standalone SVG diagram box for digital roadbook export."""
    colors = config.colors
    w = config.layout.col_diagram_w_mm
    h = config.layout.row_h_mm
    cx = w / 2.0
    cy = h / 2.0
    symbol_cy = cy
    symbol_size = 22.0
    if element.danger.value > 0:
        symbol_cy = cy - 3.8
        symbol_size = 16.0
    if element.symbol_key in ("DSS", "ASS"):
        symbol_size = 22.0

    parts: list[str] = []
    if element.is_cp:
        parts.append(
            f'<rect x="0.9" y="0.9" width="{w - 1.8:.1f}" height="{h - 1.8:.1f}" '
            f'fill="none" stroke="{colors.cp_pink}" stroke-width="1.6"/>'
        )
    if element.tulip_branches:
        parts.append(
            render_tulip(
                element.tulip_branches, cx, symbol_cy, symbol_size, element.surface_kind, colors
            )
        )
    else:
        parts.append(
            render_symbol(
                element.symbol_key, cx, symbol_cy, symbol_size, element.surface_kind, colors
            )
        )
    if element.landmarks:
        parts.append(render_landmarks_overlay(element.landmarks, cx, cy, colors))
    if element.danger.value > 0:
        bangs = "!" * element.danger.value
        parts.append(
            _centered_text(cx, cy + 10.5, 7.6, "bold", colors.danger_red, bangs)
        )
    return (
        f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {w:.0f} {h:.0f}">'
        f'{"".join(parts)}</svg>'
    )


def render_page(page: RoadbookPage, config: RoadbookConfig) -> str:
    """Render a single page to an SVG string. Raises RenderError on contract violation."""
    layout = config.layout
    colors = config.colors

    left = layout.margin_left_mm
    right = layout.page_w_mm - layout.margin_right_mm
    table_w = layout.col_distance_w_mm + layout.col_diagram_w_mm + layout.col_description_w_mm
    grid_top = layout.margin_top_mm + layout.header_h_mm
    n_rows = len(page.rows)
    grid_h = n_rows * layout.row_h_mm

    # Compact, crisp single-line header
    page_no = str(page.page_number)
    stage_line = f"{page.stage_name} — {page.stage_distance_display} km"
    ss_line = f"SS : {page.ss_display}"
    header_base_y = grid_top - 4.0
    header_parts = [
        f'<rect x="{left:.1f}" y="{grid_top - 11.2:.1f}" width="11.0" height="8.8" '
        f'rx="1.2" fill="{colors.text_primary}"/>',
        _centered_text(left + 5.5, grid_top - 6.8, 6.2, "bold", "#FFFFFF", page_no),
        _text(left + 14.5, header_base_y, 6.2, "bold", colors.text_primary, stage_line),
        _text(right, header_base_y, 5.2, "bold", colors.text_primary, ss_line, anchor="end"),
    ]

    # Row contents (borderless fills; grid drawn once below to avoid double borders)
    body = [_row(row, layout, colors) for row in page.rows]

    # Single-pass grid lines (zero overlapping double strokes)
    grid_parts: list[str] = []
    if n_rows > 0:
        x_div1 = left + layout.col_distance_w_mm
        x_div2 = x_div1 + layout.col_diagram_w_mm
        grid_parts.append(
            f'<line x1="{x_div1:.1f}" y1="{grid_top:.1f}" x2="{x_div1:.1f}" '
            f'y2="{grid_top + grid_h:.1f}" stroke="{colors.grid_stroke}" stroke-width="0.7"/>'
        )
        grid_parts.append(
            f'<line x1="{x_div2:.1f}" y1="{grid_top:.1f}" x2="{x_div2:.1f}" '
            f'y2="{grid_top + grid_h:.1f}" stroke="{colors.grid_stroke}" stroke-width="0.7"/>'
        )
        for r in range(1, n_rows):
            ry = grid_top + r * layout.row_h_mm
            grid_parts.append(
                f'<line x1="{left:.1f}" y1="{ry:.1f}" x2="{right:.1f}" '
                f'y2="{ry:.1f}" stroke="{colors.grid_stroke}" stroke-width="0.7"/>'
            )
        grid_parts.append(
            f'<rect x="{left:.1f}" y="{grid_top:.1f}" width="{table_w:.1f}" '
            f'height="{grid_h:.1f}" fill="none" stroke="{colors.grid_stroke}" stroke-width="0.9"/>'
        )

    # Footer immediately below the rendered table (no wasted gap, no duplicate top line)
    footer_y = grid_top + grid_h
    footer_parts = [_footer(page, layout, colors, footer_y)] if n_rows > 0 else []

    # Tight viewBox height? Keep canonical 148x210mm A5 contract for print & tests.
    svg = (
        '<svg xmlns="http://www.w3.org/2000/svg" width="148mm" '
        'height="210mm" viewBox="0 0 148 210">'
        f'<rect width="148" height="210" fill="{colors.background}"/>'
        f'<g id="header">{"".join(header_parts)}</g>'
        f'<g id="body">{"".join(body)}</g>'
        f'<g id="grid">{"".join(grid_parts)}</g>'
        f'<g id="footer">{"".join(footer_parts)}</g>'
        '</svg>'
    )

    if not (svg.startswith("<svg") and svg.rstrip().endswith("</svg>")):
        raise RenderError("SVG contract violated: root element malformed")
    return svg


def _footer(page, layout, colors, footer_y):
    if not page.rows:
        return ""
    left = layout.margin_left_mm
    right = layout.page_w_mm - layout.margin_right_mm
    col1_cx = left + layout.col_distance_w_mm / 2.0
    base = (
        _text(
            left + 2.0, footer_y + 7.5, 6.2, "bold",
            colors.text_primary, f"#{page.footer_marginal}",
        )
        + _centered_text(col1_cx + 6.0, footer_y + 5.6, 6.5, "bold", colors.text_primary,
                         page.footer_cum_display)
        + _text(right - 2.0, footer_y + 7.5, 6.2, "bold", colors.text_primary,
                f"+{page.footer_rel_display} km", anchor="end")
    )
    if page.imagery is not None:
        notes = ", ".join(page.imagery.ai_notes) if page.imagery.ai_notes else "visual aid"
        base += _text(
            left, footer_y + 13.5, 3.6, "italic", colors.text_muted,
            f"IMAGERY (non-FIM): {page.imagery.source} — {notes}",
        )
    return base


def _row(row: RoadbookRow, layout, colors) -> str:
    el = row.element
    row_y = row.distance_box.y
    diag = row.diagram_box
    desc = row.description_box

    # Frame around all 3 boxes for DANGER_3 / SPEED_ZONE (emitted last so it sits on top)
    frame = ""
    if el.danger.value == 3 or el.kind.value == "speed_zone":
        frame_color = colors.danger_red if el.danger.value == 3 else colors.speed_orange
        frame_x = layout.margin_left_mm
        frame_w = (layout.col_distance_w_mm + layout.col_diagram_w_mm + layout.col_description_w_mm)
        frame = (f'<rect x="{frame_x:.1f}" y="{row_y:.1f}" width="{frame_w:.1f}" '
                 f'height="{layout.row_h_mm:.1f}" fill="none" stroke="{frame_color}" '
                 f'stroke-width="1.6"/>')

    # Distance box background (borderless fill only; grid provides clean single lines)
    dist_bg = colors.background
    if row.short_prev_highlight:
        dist_bg = colors.short_green_bg
    elif el.waypoint is not None:
        wp = _WAYPOINT_COLORS.get(el.waypoint.wp_type)
        if wp:
            dist_bg = wp["dist_bg"]

    dist_parts: list[str] = []
    if dist_bg != colors.background:
        dist_parts.append(
            f'<rect x="{row.distance_box.x:.1f}" y="{row.distance_box.y:.1f}" '
            f'width="{row.distance_box.w:.1f}" height="{row.distance_box.h:.1f}" '
            f'fill="{dist_bg}" stroke="none"/>'
        )

    rel_x_offset = -2.0 if row.short_next_arrow else 0.0
    dist_parts.extend([
        f'<rect x="{row.distance_box.x + 1.4:.1f}" y="{row_y + 1.4:.1f}" width="8.6" height="6.2" '
        f'fill="{colors.text_primary}" rx="0.9"/>',
        _centered_text(row.distance_box.x + 5.7, row_y + 4.5, 4.6, "bold",
                       "#FFFFFF", row.marginal_number),
        f'<rect x="{row.distance_box.x:.1f}" y="{row_y + 9.0:.1f}" '
        f'width="{row.distance_box.w:.1f}" height="9.5" fill="{colors.track_blue}"/>',
        _centered_text(row.distance_box.x + row.distance_box.w / 2.0, row_y + 13.8,
                       7.2, "bold", "#FFFFFF", row.cum_km_display),
        _centered_text(row.distance_box.x + row.distance_box.w / 2.0 + rel_x_offset, row_y + 25.2,
                       9.0, "bold", colors.text_primary, row.rel_km_display),
    ])
    if row.short_next_arrow:
        arrow_x = row.distance_box.x + row.distance_box.w - 4.5
        arrow_y = row_y + row.distance_box.h - 2.6
        dist_parts.append(
            f'<path d="M {arrow_x:.1f} {arrow_y - 8.2:.1f} L {arrow_x:.1f} {arrow_y:.1f} '
            f'M {arrow_x - 2.4:.1f} {arrow_y - 2.4:.1f} L {arrow_x:.1f} {arrow_y:.1f} '
            f'L {arrow_x + 2.4:.1f} {arrow_y - 2.4:.1f}" fill="none" '
            f'stroke="{colors.speed_green}" stroke-width="1.8" '
            f'stroke-linecap="round" stroke-linejoin="round"/>'
        )

    if el.waypoint is not None:
        wp = _WAYPOINT_COLORS.get(el.waypoint.wp_type)
        if wp:
            badge_cx = row.distance_box.x + row.distance_box.w - 5.2
            badge_cy = row_y + 4.5
            dist_parts.append(
                f'<circle cx="{badge_cx:.1f}" cy="{badge_cy:.1f}" r="3.4" fill="{wp["bg"]}" '
                f'stroke="{colors.text_primary}" stroke-width="0.6"/>'
                + _centered_text(badge_cx, badge_cy, 4.3, "bold", wp["text"], wp["letter"])
            )

    # Diagram box (borderless; enlarged high-contrast symbol)
    cx = diag.x + diag.w / 2.0
    cy = diag.y + diag.h / 2.0
    diag_parts: list[str] = []
    if el.is_cp:
        diag_parts.append(
            f'<rect x="{diag.x + 1.0:.1f}" y="{diag.y + 1.0:.1f}" '
            f'width="{diag.w - 2.0:.1f}" height="{diag.h - 2.0:.1f}" '
            f'fill="none" stroke="{colors.cp_pink}" stroke-width="1.6"/>'
        )

    symbol_cy = cy
    symbol_size = 22.0
    if el.danger.value > 0:
        symbol_cy = cy - 3.8
        symbol_size = 16.0
    if el.symbol_key in ("DSS", "ASS"):
        symbol_size = 22.0

    if el.tulip_branches:
        diag_parts.append(
            render_tulip(el.tulip_branches, cx, symbol_cy, symbol_size, el.surface_kind, colors)
        )
    else:
        diag_parts.append(
            render_symbol(el.symbol_key, cx, symbol_cy, symbol_size, el.surface_kind, colors)
        )
    if el.landmarks:
        diag_parts.append(render_landmarks_overlay(el.landmarks, cx, cy, colors))
    if el.danger.value > 0:
        diag_parts.append(
            _centered_text(cx, cy + 10.5, 7.6, "bold", colors.danger_red, "!" * el.danger.value)
        )

    # Description box (height = 32.0 mm; enlarged crisp sunlight-readable text)
    desc_parts: list[str] = []
    desc_lines: list[tuple[str, str, float, str]] = []
    if el.bearing_deg is not None:
        desc_lines.append((f"{el.bearing_deg}°", "bold", 9.2, colors.text_primary))
    seen_notes: set[str] = set()
    for tok in el.annotations:
        clean = _format_note(tok)
        if not clean or clean in seen_notes:
            continue
        seen_notes.add(clean)
        desc_lines.append((clean, "bold", 5.4, colors.text_primary))
    if el.speed_limit_kph is not None:
        desc_lines.append((f"DZ {el.speed_limit_kph}", "bold", 6.2, colors.danger_red))

    y_cursor = desc.y + 9.0
    for text, weight, size, color in desc_lines[:3]:
        desc_parts.append(_text(desc.x + 3.5, y_cursor, size, weight, color, text))
        y_cursor += size + 2.0

    return (
        f'<g id="row-{row.marginal_number}">'
        f'{"".join(dist_parts)}'
        f'{"".join(diag_parts)}'
        f'{"".join(desc_parts)}'
        f'{frame}'
        '</g>'
    )
