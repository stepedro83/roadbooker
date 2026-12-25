"""SVG symbol registry — pure string fragments, no rendering pipeline."""

import logging
import math
from typing import Callable

from roadbooker.config import ColorPalette
from roadbooker.models import LandmarkHint, TrackSurfaceKind, TulipBranch

log = logging.getLogger(__name__)

_OFF_TRACK_DASH = 'stroke-dasharray="2.5,1.5"'


def _dash(surface_kind: TrackSurfaceKind) -> str:
    return _OFF_TRACK_DASH if surface_kind == TrackSurfaceKind.OFF_TRACK else ""


def _line(cx, cy, size, d, *, color, width=2.2):
    return (f'<path d="{d}" fill="none" stroke="{color}" stroke-width="{width}" '
            f'stroke-linecap="round" stroke-linejoin="round"/>')


def _straight(cx, cy, size, sk, colors):
    h = size / 2.0
    stem = f"M {cx:.2f} {cy + h:.2f} L {cx:.2f} {cy - h * 0.85:.2f}"
    head = (
        f"M {cx - h * 0.38:.2f} {cy - h * 0.35:.2f} "
        f"L {cx:.2f} {cy - h * 0.85:.2f} "
        f"L {cx + h * 0.38:.2f} {cy - h * 0.35:.2f}"
    )
    return (
        f'<path d="{stem}" fill="none" stroke="{colors.track_blue}" stroke-width="2.0" '
        f'stroke-linecap="round" {_dash(sk)}/>'
        f'<path d="{head}" fill="none" stroke="{colors.track_blue}" stroke-width="2.0" '
        f'stroke-linecap="round" stroke-linejoin="round"/>'
    )


def _turn_slight(cx, cy, size, sk, colors, side):
    h = size / 2.0
    sign = -1.0 if side == "left" else 1.0
    tx = cx + sign * h * 0.72
    ty = cy - h * 0.72
    stem = f"M {cx:.2f} {cy + h:.2f} L {cx:.2f} {cy + h * 0.05:.2f} L {tx:.2f} {ty:.2f}"
    # Arrowhead at 45 degrees pointing toward (tx, ty)
    head = (
        f"M {tx - sign * h * 0.42:.2f} {ty + h * 0.04:.2f} "
        f"L {tx:.2f} {ty:.2f} "
        f"L {tx - sign * h * 0.04:.2f} {ty + h * 0.42:.2f}"
    )
    return (
        f'<path d="{stem}" fill="none" stroke="{colors.track_blue}" stroke-width="2.0" '
        f'stroke-linecap="round" stroke-linejoin="round" {_dash(sk)}/>'
        f'<path d="{head}" fill="none" stroke="{colors.track_blue}" stroke-width="2.0" '
        f'stroke-linecap="round" stroke-linejoin="round"/>'
    )


def _turn(cx, cy, size, sk, colors, side):
    h = size / 2.0
    sign = -1.0 if side == "left" else 1.0
    tx = cx + sign * h * 0.85
    ty = cy - h * 0.15
    stem = f"M {cx:.2f} {cy + h:.2f} L {cx:.2f} {ty:.2f} L {tx:.2f} {ty:.2f}"
    head = (
        f"M {tx - sign * h * 0.36:.2f} {ty - h * 0.32:.2f} "
        f"L {tx:.2f} {ty:.2f} "
        f"L {tx - sign * h * 0.36:.2f} {ty + h * 0.32:.2f}"
    )
    return (
        f'<path d="{stem}" fill="none" stroke="{colors.track_blue}" stroke-width="2.0" '
        f'stroke-linecap="round" stroke-linejoin="round" {_dash(sk)}/>'
        f'<path d="{head}" fill="none" stroke="{colors.track_blue}" stroke-width="2.0" '
        f'stroke-linecap="round" stroke-linejoin="round"/>'
    )


def _hairpin(cx, cy, size, sk, colors, side):
    h = size / 2.0
    r = max(h * 0.42, 2.2)
    sign = -1.0 if side == "left" else 1.0
    sweep = 0 if side == "left" else 1
    x_in = cx - sign * r
    x_out = cx + sign * r
    y_top = cy - h * 0.35
    y_end = cy + h * 0.80
    stem = (
        f"M {x_in:.2f} {cy + h:.2f} L {x_in:.2f} {y_top:.2f} "
        f"A {r:.2f} {r:.2f} 0 0 {sweep} {x_out:.2f} {y_top:.2f} "
        f"L {x_out:.2f} {y_end:.2f}"
    )
    head = (
        f"M {x_out - h * 0.30:.2f} {y_end - h * 0.35:.2f} "
        f"L {x_out:.2f} {y_end:.2f} "
        f"L {x_out + h * 0.30:.2f} {y_end - h * 0.35:.2f}"
    )
    return (
        f'<path d="{stem}" fill="none" stroke="{colors.track_blue}" stroke-width="2.0" '
        f'stroke-linecap="round" stroke-linejoin="round" {_dash(sk)}/>'
        f'<path d="{head}" fill="none" stroke="{colors.track_blue}" stroke-width="2.0" '
        f'stroke-linecap="round" stroke-linejoin="round"/>'
    )


def _circle_text(cx, cy, size, letter, colors, fill=None, stroke=None):
    h = size / 2.0
    r = h * 0.72
    fill = colors.background if fill is None else fill
    stroke = stroke or colors.track_blue
    font = max(size * 0.28, 4.0)
    return (f'<circle cx="{cx:.2f}" cy="{cy:.2f}" r="{r:.2f}" fill="{fill}" stroke="{stroke}" '
            f'stroke-width="1.2"/>'
            f'<text x="{cx:.2f}" y="{cy:.2f}" text-anchor="middle" dominant-baseline="central" '
            f'font-family="Arial, Helvetica, sans-serif" font-size="{font:.1f}" '
            f'font-weight="bold" fill="{stroke}">{letter}</text>')


def _filled_circle(cx, cy, size, fill, stroke):
    r = size / 2.0
    return (f'<circle cx="{cx:.2f}" cy="{cy:.2f}" r="{r:.2f}" fill="{fill}" stroke="{stroke}" '
            f'stroke-width="1.4"/>')


def _finish_circle(cx, cy, size, color):
    r = size / 2.0
    cross = (f"M {cx - r * 0.7:.2f} {cy - r * 0.7:.2f} L {cx + r * 0.7:.2f} {cy + r * 0.7:.2f} "
             f"M {cx + r * 0.7:.2f} {cy - r * 0.7:.2f} L {cx - r * 0.7:.2f} {cy + r * 0.7:.2f}")
    return (f'<circle cx="{cx:.2f}" cy="{cy:.2f}" r="{r:.2f}" fill="none" stroke="{color}" '
            f'stroke-width="2.0"/>'
            f'<path d="{cross}" stroke="{color}" stroke-width="1.4" fill="none"/>')


def _bump(cx, cy, size, colors):
    h = size / 2.0
    d = (f"M {cx - h:.2f} {cy + h * 0.35:.2f} Q {cx:.2f} {cy - h * 1.25:.2f} "
          f"{cx + h:.2f} {cy + h * 0.35:.2f}")
    return _line(cx, cy, size, d, color=colors.speed_orange)


def _dip(cx, cy, size, colors):
    h = size / 2.0
    d = (f"M {cx - h:.2f} {cy - h * 0.35:.2f} Q {cx:.2f} {cy + h * 1.25:.2f} "
          f"{cx + h:.2f} {cy - h * 0.35:.2f}")
    return _line(cx, cy, size, d, color=colors.water_blue)


def _ditch(cx, cy, size, colors):
    h = size / 2.0
    d = (f"M {cx - h:.2f} {cy - h * 0.9:.2f} L {cx:.2f} {cy + h * 0.9:.2f} "
         f"L {cx + h:.2f} {cy - h * 0.9:.2f}")
    return _line(cx, cy, size, d, color=colors.danger_red)


def _bridge(cx, cy, size, colors):
    h = size / 2.0
    d = (f"M {cx - h:.2f} {cy + h * 0.55:.2f} L {cx - h:.2f} {cy - h * 0.15:.2f} "
         f"Q {cx:.2f} {cy - h * 1.3:.2f} {cx + h:.2f} {cy - h * 0.15:.2f} "
         f"L {cx + h:.2f} {cy + h * 0.55:.2f}")
    return _line(cx, cy, size, d, color=colors.track_blue)


def _water(cx, cy, size, colors):
    h = size / 2.0
    waves = ""
    for dy in (-0.45, 0.0, 0.45):
        waves += (f"M {cx - h:.2f} {cy + h * dy:.2f} "
                  f"Q {cx - h * 0.5:.2f} {cy + h * dy - h * 0.36:.2f} "
                  f"{cx:.2f} {cy + h * dy:.2f} "
                  f"Q {cx + h * 0.5:.2f} {cy + h * dy + h * 0.36:.2f} "
                  f"{cx + h:.2f} {cy + h * dy:.2f} ")
    return (f'<path d="{waves}" fill="none" stroke="{colors.water_blue}" '
            f'stroke-width="2.0" stroke-linecap="round"/>')


def _danger(cx, cy, size, n, colors):
    font = max(size * (0.85 if n == 1 else (0.72 if n == 2 else 0.58)), 6.0)
    return (f'<text x="{cx:.2f}" y="{cy:.2f}" text-anchor="middle" dominant-baseline="central" '
            f'font-family="Arial, Helvetica, sans-serif" font-size="{font:.1f}" '
            f'font-weight="bold" fill="{colors.danger_red}">{"!" * n}</text>')


def _up_hill(cx, cy, size, colors):
    h = size / 2.0
    d = (f"M {cx - h * 0.9:.2f} {cy + h * 0.55:.2f} L {cx + h * 0.9:.2f} {cy - h * 0.55:.2f} "
         f"M {cx + h * 0.9:.2f} {cy - h * 0.55:.2f} L {cx - h * 0.12:.2f} {cy - h * 0.35:.2f} "
         f"M {cx + h * 0.9:.2f} {cy - h * 0.55:.2f} L {cx + h * 0.22:.2f} {cy + h * 0.28:.2f}")
    return _line(cx, cy, size, d, color=colors.speed_orange, width=2.4)


def _down_hill(cx, cy, size, colors):
    h = size / 2.0
    d = (f"M {cx - h * 0.9:.2f} {cy - h * 0.55:.2f} L {cx + h * 0.9:.2f} {cy + h * 0.55:.2f} "
         f"M {cx + h * 0.9:.2f} {cy + h * 0.55:.2f} L {cx - h * 0.12:.2f} {cy + h * 0.35:.2f} "
         f"M {cx + h * 0.9:.2f} {cy + h * 0.55:.2f} L {cx + h * 0.22:.2f} {cy - h * 0.28:.2f}")
    return _line(cx, cy, size, d, color=colors.speed_orange, width=2.4)


def _fallback(cx, cy, size, colors):
    return (f'<circle cx="{cx:.2f}" cy="{cy:.2f}" r="{size / 2.0:.2f}" fill="none" '
            f'stroke="{colors.text_muted}" stroke-width="1.0" stroke-dasharray="2,1.5"/>')


_REGISTRY: dict[str, Callable] = {
    "STRAIGHT": lambda cx, cy, size, sk, colors: _straight(cx, cy, size, sk, colors),
    "TURN_SLIGHT_LEFT": lambda cx, cy, size, sk, colors: _turn_slight(
        cx, cy, size, sk, colors, "left"
    ),
    "TURN_SLIGHT_RIGHT": lambda cx, cy, size, sk, colors: _turn_slight(
        cx, cy, size, sk, colors, "right"
    ),
    "TURN_LEFT": lambda cx, cy, size, sk, colors: _turn(cx, cy, size, sk, colors, "left"),
    "TURN_RIGHT": lambda cx, cy, size, sk, colors: _turn(cx, cy, size, sk, colors, "right"),
    "HAIRPIN_LEFT": lambda cx, cy, size, sk, colors: _hairpin(cx, cy, size, sk, colors, "left"),
    "HAIRPIN_RIGHT": lambda cx, cy, size, sk, colors: _hairpin(cx, cy, size, sk, colors, "right"),
    "DSS": lambda cx, cy, size, sk, colors: _circle_text(cx, cy, size, "DSS", colors),
    "ASS": lambda cx, cy, size, sk, colors: _circle_text(cx, cy, size, "ASS", colors),
    "START": lambda cx, cy, size, sk, colors: _filled_circle(
        cx, cy, size, colors.track_blue, colors.grid_stroke
    ),
    "FINISH": lambda cx, cy, size, sk, colors: _finish_circle(cx, cy, size, colors.grid_stroke),
    "CP": lambda cx, cy, size, sk, colors: _filled_circle(
        cx, cy, size, colors.cp_pink, colors.grid_stroke
    ),
    "DZ": lambda cx, cy, size, sk, colors: _filled_circle(
        cx, cy, size, colors.speed_orange, colors.grid_stroke
    ),
    "FZ": lambda cx, cy, size, sk, colors: _filled_circle(
        cx, cy, size, colors.speed_green, colors.grid_stroke
    ),
    "DANGER_1": lambda cx, cy, size, sk, colors: _danger(cx, cy, size, 1, colors),
    "DANGER_2": lambda cx, cy, size, sk, colors: _danger(cx, cy, size, 2, colors),
    "DANGER_3": lambda cx, cy, size, sk, colors: _danger(cx, cy, size, 3, colors),
    "UP_HILL": lambda cx, cy, size, sk, colors: _up_hill(cx, cy, size, colors),
    "DOWN_HILL": lambda cx, cy, size, sk, colors: _down_hill(cx, cy, size, colors),
    "BUMP": lambda cx, cy, size, sk, colors: _bump(cx, cy, size, colors),
    "DIP": lambda cx, cy, size, sk, colors: _dip(cx, cy, size, colors),
    "DITCH": lambda cx, cy, size, sk, colors: _ditch(cx, cy, size, colors),
    "BRIDGE": lambda cx, cy, size, sk, colors: _bridge(cx, cy, size, colors),
    "FORD": lambda cx, cy, size, sk, colors: _water(cx, cy, size, colors),
    "WATER_CROSSING": lambda cx, cy, size, sk, colors: _water(cx, cy, size, colors),
}

SYMBOL_REGISTRY: dict[str, Callable] = _REGISTRY


def render_tulip(
    branches: tuple[TulipBranch, ...],
    cx: float,
    cy: float,
    size_mm: float,
    incoming_surface: TrackSurfaceKind,
    colors: ColorPalette,
) -> str:
    """Render a multi-branch FIM tulip junction diagram as an SVG fragment."""
    h = size_mm / 2.0
    stem_len = h
    ray_len = h * 0.9

    parts: list[str] = []

    # Incoming stem from bottom dot to junction center
    dot_y = cy + stem_len
    parts.append(
        f'<path d="M {cx:.2f} {dot_y:.2f} L {cx:.2f} {cy:.2f}" fill="none" '
        f'stroke="{colors.track_blue}" stroke-width="2.0" '
        f'stroke-linecap="round" {_dash(incoming_surface)}/>'
    )
    parts.append(
        f'<circle cx="{cx:.2f}" cy="{dot_y:.2f}" r="1.40" fill="{colors.track_blue}"/>'
    )

    # Draw untaken branches first so taken blue track renders on top
    for branch in branches:
        if branch.is_taken:
            continue
        rad = math.radians(branch.angle_deg)
        tx = cx + math.sin(rad) * ray_len
        ty = cy - math.cos(rad) * ray_len
        sw = "1.5" if branch.surface_kind == TrackSurfaceKind.ROAD else "1.1"
        parts.append(
            f'<path d="M {cx:.2f} {cy:.2f} L {tx:.2f} {ty:.2f}" fill="none" '
            f'stroke="#222222" stroke-width="{sw}" '
            f'stroke-linecap="round" {_dash(branch.surface_kind)}/>'
        )

    # Draw taken branches on top with solid directional arrowhead
    for branch in branches:
        if not branch.is_taken:
            continue
        rad = math.radians(branch.angle_deg)
        ux = math.sin(rad)
        uy = -math.cos(rad)
        tx = cx + ux * ray_len
        ty = cy + uy * ray_len
        parts.append(
            f'<path d="M {cx:.2f} {cy:.2f} L {tx:.2f} {ty:.2f}" fill="none" '
            f'stroke="{colors.track_blue}" stroke-width="2.2" '
            f'stroke-linecap="round" {_dash(branch.surface_kind)}/>'
        )
        # Arrowhead triangle aligned along (ux, uy)
        head_len = max(h * 0.34, 2.2)
        head_half_w = head_len * 0.52
        px, py = -uy, ux
        bx = tx - ux * head_len
        by = ty - uy * head_len
        lx = bx + px * head_half_w
        ly = by + py * head_half_w
        rx = bx - px * head_half_w
        ry = by - py * head_half_w
        parts.append(
            f'<polygon points="{tx:.2f},{ty:.2f} {lx:.2f},{ly:.2f} {rx:.2f},{ry:.2f}" '
            f'fill="{colors.track_blue}"/>'
        )

    return "".join(parts)


def render_landmark_icon(
    kind: str, x: float, y: float, colors: ColorPalette
) -> str:
    """Render a compact (~5 mm) FIM landmark vector pictogram centered at (x, y)."""
    k = kind.upper()
    if k in ("BUILDING", "HUT"):
        return (
            f'<path d="M {x - 2.2:.2f} {y + 2.0:.2f} L {x - 2.2:.2f} {y - 0.3:.2f} '
            f'L {x:.2f} {y - 2.2:.2f} L {x + 2.2:.2f} {y - 0.3:.2f} '
            f'L {x + 2.2:.2f} {y + 2.0:.2f} Z" fill="none" stroke="#222222" '
            f'stroke-width="0.7" stroke-linejoin="round"/>'
        )
    if k == "VILLAGE":
        return (
            f'<path d="M {x - 2.8:.2f} {y + 2.0:.2f} L {x - 2.8:.2f} {y - 0.1:.2f} '
            f'L {x - 1.2:.2f} {y - 1.6:.2f} L {x + 0.4:.2f} {y - 0.1:.2f} '
            f'L {x + 0.4:.2f} {y + 2.0:.2f} Z '
            f'M {x + 0.1:.2f} {y + 2.0:.2f} L {x + 0.1:.2f} {y - 0.8:.2f} '
            f'L {x + 1.6:.2f} {y - 2.3:.2f} L {x + 3.0:.2f} {y - 0.8:.2f} '
            f'L {x + 3.0:.2f} {y + 2.0:.2f} Z" fill="#FFFFFF" stroke="#222222" '
            f'stroke-width="0.65" stroke-linejoin="round"/>'
        )
    if k == "RUINS":
        return (
            f'<path d="M {x - 2.2:.2f} {y + 2.0:.2f} L {x - 2.2:.2f} {y - 0.6:.2f} '
            f'L {x - 0.2:.2f} {y - 1.8:.2f} L {x + 2.2:.2f} {y - 0.2:.2f} '
            f'L {x + 2.2:.2f} {y + 2.0:.2f} Z" fill="none" stroke="#555555" '
            f'stroke-width="0.7" stroke-dasharray="1.1,0.7"/>'
        )
    if k == "CHURCH":
        return (
            f'<path d="M {x - 1.9:.2f} {y + 2.1:.2f} L {x - 1.9:.2f} {y + 0.1:.2f} '
            f'L {x:.2f} {y - 1.1:.2f} L {x + 1.9:.2f} {y + 0.1:.2f} '
            f'L {x + 1.9:.2f} {y + 2.1:.2f} Z '
            f'M {x:.2f} {y - 1.1:.2f} L {x:.2f} {y - 2.8:.2f} '
            f'M {x - 0.9:.2f} {y - 2.1:.2f} L {x + 0.9:.2f} {y - 2.1:.2f}" '
            f'fill="none" stroke="#222222" stroke-width="0.7"/>'
        )
    if k == "TREE":
        return (
            f'<line x1="{x:.2f}" y1="{y + 0.8:.2f}" x2="{x:.2f}" y2="{y + 2.4:.2f}" '
            f'stroke="#5D4037" stroke-width="0.8"/>'
            f'<polygon points="{x:.2f},{y - 2.5:.2f} {x - 2.0:.2f},{y + 1.0:.2f} '
            f'{x + 2.0:.2f},{y + 1.0:.2f}" fill="{colors.speed_green}" '
            f'stroke="#1B5E20" stroke-width="0.35"/>'
        )
    if k == "FOREST":
        return (
            f'<polygon points="{x - 1.2:.2f},{y - 2.0:.2f} {x - 2.8:.2f},{y + 1.3:.2f} '
            f'{x + 0.4:.2f},{y + 1.3:.2f}" fill="{colors.speed_green}" '
            f'stroke="#1B5E20" stroke-width="0.3"/>'
            f'<polygon points="{x + 1.1:.2f},{y - 2.5:.2f} {x - 0.7:.2f},{y + 1.1:.2f} '
            f'{x + 2.9:.2f},{y + 1.1:.2f}" fill="#388E3C" '
            f'stroke="#1B5E20" stroke-width="0.3"/>'
            f'<line x1="{x - 1.2:.2f}" y1="{y + 1.3:.2f}" x2="{x - 1.2:.2f}" y2="{y + 2.4:.2f}" '
            f'stroke="#5D4037" stroke-width="0.7"/>'
            f'<line x1="{x + 1.1:.2f}" y1="{y + 1.1:.2f}" x2="{x + 1.1:.2f}" y2="{y + 2.4:.2f}" '
            f'stroke="#5D4037" stroke-width="0.7"/>'
        )
    if k in ("WATER", "FORD"):
        stroke_c = colors.track_blue if k == "FORD" else colors.water_blue
        return (
            f'<path d="M {x - 2.6:.2f} {y - 0.7:.2f} Q {x - 1.3:.2f} {y - 1.7:.2f} '
            f'{x:.2f} {y - 0.7:.2f} T {x + 2.6:.2f} {y - 0.7:.2f} '
            f'M {x - 2.6:.2f} {y + 1.0:.2f} Q {x - 1.3:.2f} {y:.2f} '
            f'{x:.2f} {y + 1.0:.2f} T {x + 2.6:.2f} {y + 1.0:.2f}" '
            f'fill="none" stroke="{stroke_c}" stroke-width="0.85" stroke-linecap="round"/>'
        )
    if k == "SPRING":
        return (
            f'<circle cx="{x:.2f}" cy="{y:.2f}" r="1.9" fill="{colors.water_blue}" '
            f'stroke="{colors.track_blue}" stroke-width="0.6"/>'
            f'<circle cx="{x - 0.5:.2f}" cy="{y - 0.5:.2f}" r="0.5" fill="#FFFFFF"/>'
        )
    if k == "BRIDGE":
        return (
            f'<path d="M {x - 2.6:.2f} {y - 1.3:.2f} L {x - 1.6:.2f} {y - 0.4:.2f} '
            f'L {x + 1.6:.2f} {y - 0.4:.2f} L {x + 2.6:.2f} {y - 1.3:.2f} '
            f'M {x - 2.6:.2f} {y + 1.3:.2f} L {x - 1.6:.2f} {y + 0.4:.2f} '
            f'L {x + 1.6:.2f} {y + 0.4:.2f} L {x + 2.6:.2f} {y + 1.3:.2f}" '
            f'fill="none" stroke="#222222" stroke-width="0.75"/>'
        )
    if k in ("POWERLINE", "TOWER"):
        return (
            f'<path d="M {x - 1.6:.2f} {y + 2.3:.2f} L {x:.2f} {y - 2.4:.2f} '
            f'L {x + 1.6:.2f} {y + 2.3:.2f} '
            f'M {x - 2.3:.2f} {y - 1.0:.2f} L {x + 2.3:.2f} {y - 1.0:.2f} '
            f'M {x - 1.8:.2f} {y + 0.3:.2f} L {x + 1.8:.2f} {y + 0.3:.2f}" '
            f'fill="none" stroke="#444444" stroke-width="0.7"/>'
        )
    if k == "RAILWAY":
        return (
            f'<path d="M {x - 2.6:.2f} {y:.2f} L {x + 2.6:.2f} {y:.2f} '
            f'M {x - 1.6:.2f} {y - 1.1:.2f} L {x - 1.6:.2f} {y + 1.1:.2f} '
            f'M {x:.2f} {y - 1.1:.2f} L {x:.2f} {y + 1.1:.2f} '
            f'M {x + 1.6:.2f} {y - 1.1:.2f} L {x + 1.6:.2f} {y + 1.1:.2f}" '
            f'fill="none" stroke="#222222" stroke-width="0.75"/>'
        )
    if k in ("GATE", "GRID", "FENCE"):
        col = colors.danger_red if k == "GATE" else "#333333"
        return (
            f'<path d="M {x - 2.5:.2f} {y - 1.4:.2f} L {x - 2.5:.2f} {y + 1.8:.2f} '
            f'M {x + 2.5:.2f} {y - 1.4:.2f} L {x + 2.5:.2f} {y + 1.8:.2f} '
            f'M {x - 2.5:.2f} {y - 0.6:.2f} L {x + 2.5:.2f} {y - 0.6:.2f} '
            f'M {x - 2.5:.2f} {y + 0.8:.2f} L {x + 2.5:.2f} {y + 0.8:.2f}" '
            f'fill="none" stroke="{col}" stroke-width="0.75"/>'
        )
    if k in ("PEAK", "CLIFF", "QUARRY"):
        return (
            f'<path d="M {x - 2.6:.2f} {y + 2.0:.2f} L {x:.2f} {y - 2.2:.2f} '
            f'L {x + 2.6:.2f} {y + 2.0:.2f} Z" fill="none" stroke="#5D4037" '
            f'stroke-width="0.75" stroke-linejoin="round"/>'
        )
    if k in ("MONUMENT", "CEMETERY"):
        return (
            f'<path d="M {x:.2f} {y - 2.4:.2f} L {x:.2f} {y + 2.2:.2f} '
            f'M {x - 1.4:.2f} {y - 0.8:.2f} L {x + 1.4:.2f} {y - 0.8:.2f} '
            f'M {x - 1.8:.2f} {y + 2.2:.2f} L {x + 1.8:.2f} {y + 2.2:.2f}" '
            f'fill="none" stroke="#444444" stroke-width="0.75"/>'
        )
    if k == "FUEL":
        return (
            f'<rect x="{x - 2.0:.2f}" y="{y - 2.1:.2f}" width="4.0" height="4.2" rx="0.5" '
            f'fill="{colors.speed_orange}" stroke="#222222" stroke-width="0.6"/>'
            f'<text x="{x:.2f}" y="{y + 0.1:.2f}" text-anchor="middle" '
            f'dominant-baseline="central" font-family="Arial, sans-serif" '
            f'font-size="3.0" font-weight="bold" fill="#FFFFFF">F</text>'
        )
    if k == "CAMP":
        return (
            f'<path d="M {x - 2.5:.2f} {y + 2.0:.2f} L {x:.2f} {y - 2.1:.2f} '
            f'L {x + 2.5:.2f} {y + 2.0:.2f} Z '
            f'M {x:.2f} {y - 0.1:.2f} L {x:.2f} {y + 2.0:.2f}" '
            f'fill="none" stroke="#1565C0" stroke-width="0.75"/>'
        )
    return (
        f'<circle cx="{x:.2f}" cy="{y:.2f}" r="1.4" fill="{colors.text_muted}"/>'
    )


def render_landmarks_overlay(
    landmarks: tuple[LandmarkHint, ...],
    cx: float,
    cy: float,
    colors: ColorPalette,
) -> str:
    """Place compact landmark pictograms along left/right edges of a diagram box."""
    if not landmarks:
        return ""

    left_slots = [(cx - 16.5, cy - 6.5), (cx - 16.5, cy + 6.5)]
    right_slots = [(cx + 16.5, cy - 6.5), (cx + 16.5, cy + 6.5)]
    left_used = 0
    right_used = 0
    center_used = 0
    parts: list[str] = []

    for lm in landmarks:
        if lm.side == "L" and left_used < len(left_slots):
            lx, ly = left_slots[left_used]
            left_used += 1
            parts.append(render_landmark_icon(lm.kind, lx, ly, colors))
        elif lm.side == "R" and right_used < len(right_slots):
            rx, ry = right_slots[right_used]
            right_used += 1
            parts.append(render_landmark_icon(lm.kind, rx, ry, colors))
        elif lm.side in ("AHEAD", "ON") and center_used < 1:
            if left_used < len(left_slots):
                lx, ly = (cx - 16.5, cy) if left_used == 0 else left_slots[left_used]
                left_used += 1
                parts.append(render_landmark_icon(lm.kind, lx, ly, colors))
                center_used += 1
            elif right_used < len(right_slots):
                rx, ry = (cx + 16.5, cy) if right_used == 0 else right_slots[right_used]
                right_used += 1
                parts.append(render_landmark_icon(lm.kind, rx, ry, colors))
                center_used += 1

    return "".join(parts)


def render_symbol(
    symbol_key: str,
    cx: float,
    cy: float,
    size_mm: float,
    surface_kind: TrackSurfaceKind,
    colors: ColorPalette,
) -> str:
    """Return an SVG fragment for the symbol; never crashes."""
    builder = _REGISTRY.get(symbol_key)
    if builder is None:
        log.warning("Unknown symbol_key %r — rendering fallback", symbol_key)
        return _fallback(cx, cy, size_mm, colors)
    return builder(cx, cy, size_mm, surface_kind, colors)
