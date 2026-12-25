"""Pure spherical geometry, track normalization, and Douglas-Peucker simplification."""

import math
from typing import Optional

from roadbooker.errors import InputError
from roadbooker.models import (
    GpxData,
    Stage,
    TrackPoint,
    TrackSurfaceKind,
)

EARTH_RADIUS_KM = 6371.0088


def haversine_km(lat1: float, lon1: float, lat2: float, lon2: float) -> float:
    """Great-circle distance between two points, in km."""
    phi1 = math.radians(lat1)
    phi2 = math.radians(lat2)
    delta_phi = math.radians(lat2 - lat1)
    delta_lambda = math.radians(lon2 - lon1)
    a = (
        math.sin(delta_phi / 2.0) ** 2
        + math.cos(phi1) * math.cos(phi2) * math.sin(delta_lambda / 2.0) ** 2
    )
    a = min(1.0, max(0.0, a))
    return 2.0 * EARTH_RADIUS_KM * math.asin(math.sqrt(a))


def bearing_deg(lat1: float, lon1: float, lat2: float, lon2: float) -> float:
    """Initial forward azimuth from (lat1, lon1) to (lat2, lon2), in [0.0, 360.0)."""
    phi1 = math.radians(lat1)
    phi2 = math.radians(lat2)
    delta_lambda = math.radians(lon2 - lon1)
    y = math.sin(delta_lambda) * math.cos(phi2)
    x = math.cos(phi1) * math.sin(phi2) - math.sin(phi1) * math.cos(phi2) * math.cos(delta_lambda)
    return (math.degrees(math.atan2(y, x)) + 360.0) % 360.0


def heading_delta_deg(bearing_in: float, bearing_out: float) -> float:
    """Signed turn angle in [-180.0, 180.0]; negative = left, positive = right."""
    delta = (bearing_out - bearing_in + 180.0) % 360.0 - 180.0
    # Normalize to [-180, 180] (the mod can yield exactly 180 or -180)
    if delta == -180.0:
        delta = 180.0
    return delta


def normalize_tracks(gpx_data: GpxData) -> list[Stage]:
    """Flatten GPX tracks (or routes fallback) into immutable Stage objects."""
    raw_tracks = gpx_data.tracks if gpx_data.tracks else gpx_data.routes
    if not raw_tracks:
        raise InputError("GPX contains no tracks or routes")
    stages: list[Stage] = []
    for index, track in enumerate(raw_tracks):
        if len(track) < 2:
            raise InputError(f"Track {index + 1} has fewer than 2 valid points")

        cum = 0.0
        points: list[TrackPoint] = []
        n = len(track)

        bearings: list[float] = []
        for j in range(n):
            if j < n - 1:
                nxt = track[j + 1]
                bearings.append(bearing_deg(track[j].lat, track[j].lon, nxt.lat, nxt.lon))
            else:
                bearings.append(bearings[-1] if bearings else 0.0)

        for j in range(n):
            if j == 0:
                seg = 0.0
            else:
                seg = haversine_km(track[j - 1].lat, track[j - 1].lon, track[j].lat, track[j].lon)
            cum += seg
            if j == 0:
                delta = 0.0
            elif j == n - 1:
                delta = 0.0
            else:
                delta = heading_delta_deg(bearings[j - 1], bearings[j])
            points.append(
                TrackPoint(
                    lat=track[j].lat,
                    lon=track[j].lon,
                    ele=track[j].ele,
                    cum_km=cum,
                    seg_km=seg,
                    bearing_deg=bearings[j],
                    heading_delta_deg=delta,
                    surface_kind=TrackSurfaceKind.TRACK,
                )
            )

        if len(raw_tracks) == 1:
            stage_wps = gpx_data.waypoints
        else:
            stage_wps = tuple(
                wp
                for wp in gpx_data.waypoints
                if any(haversine_km(wp.lat, wp.lon, p.lat, p.lon) <= 5.0 for p in points)
            )

        stages.append(
            Stage(
                index=index + 1,
                name=f"STAGE {index + 1}",
                selection=None,
                distance_km=cum,
                ss_km=cum,
                points=tuple(points),
                waypoints=stage_wps,
                osm_available=False,
            )
        )
    return stages


def simplify_points(
    points: tuple[TrackPoint, ...],
    tolerance_m: float,
    pinned_indices: Optional[set[int]] = None,
) -> list[int]:
    """Iterative Ramer-Douglas-Peucker over a local equirectangular projection.

    Returns sorted retained indices. Always retains first/last and pinned indices.
    """
    n = len(points)
    if n == 0:
        return []
    if n <= 2:
        return list(range(n))

    # Local equirectangular projection around the track centroid
    lat0 = sum(p.lat for p in points) / n
    lon0 = sum(p.lon for p in points) / n
    cos_lat = math.cos(math.radians(lat0))
    R_M = EARTH_RADIUS_KM * 1000.0

    xy = [
        (
            (p.lon - lon0) * math.radians(1.0) * R_M * cos_lat,
            (p.lat - lat0) * math.radians(1.0) * R_M,
        )
        for p in points
    ]

    keep = [False] * n
    keep[0] = True
    keep[n - 1] = True
    if pinned_indices:
        for i in pinned_indices:
            if 0 < i < n - 1:
                keep[i] = True

    stack = [(0, n - 1)]
    while stack:
        a, b = stack.pop()
        ax, ay = xy[a]
        bx, by = xy[b]
        dx = bx - ax
        dy = by - ay
        seg_len_sq = dx * dx + dy * dy
        max_d = -1.0
        max_i = -1
        for i in range(a + 1, b):
            px, py = xy[i]
            if seg_len_sq == 0.0:
                d = math.hypot(px - ax, py - ay)
            else:
                t = ((px - ax) * dx + (py - ay) * dy) / seg_len_sq
                t = max(0.0, min(1.0, t))
                d = math.hypot(px - (ax + t * dx), py - (ay + t * dy))
            if d > max_d:
                max_d = d
                max_i = i
        if max_d > tolerance_m and max_i != -1:
            keep[max_i] = True
            stack.append((a, max_i))
            stack.append((max_i, b))

    return sorted(i for i, v in enumerate(keep) if v)
