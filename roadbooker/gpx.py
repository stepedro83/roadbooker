"""GPX parsing — gpxpy wrapper with lenient validation and clean errors."""

import logging
import math
import xml.etree.ElementTree as ET
from datetime import datetime
from pathlib import Path
from typing import Optional, Union

import gpxpy
import gpxpy.gpx

from roadbooker.errors import InputError
from roadbooker.models import GpxData, RawPoint, Waypoint, WaypointType, default_waypoint_radii

log = logging.getLogger(__name__)

_WAYPOINT_PREFIX_MAP = {
    "WPV": WaypointType.WPV,
    "WPE": WaypointType.WPE,
    "WPM": WaypointType.WPM,
    "WPS": WaypointType.WPS,
    "WPC": WaypointType.WPC,
    "WPN": WaypointType.WPN,
}


def parse_gpx(path: Union[str, Path]) -> GpxData:
    """Parse a GPX file from disk. Raises FileNotFoundError or InputError."""
    path = Path(path)
    if not path.exists():
        raise FileNotFoundError(f"GPX file not found: {path}")
    try:
        xml_text = path.read_text(encoding="utf-8")
    except OSError as exc:
        raise InputError(f"Cannot read GPX file {path}: {exc}") from exc
    return parse_gpx_string(xml_text, str(path))


def parse_gpx_string(xml_text: str, source_name: str = "<memory>") -> GpxData:
    """Parse GPX XML text. Raises InputError on malformed XML or empty track."""
    try:
        gpx = gpxpy.parse(xml_text)
    except gpxpy.gpx.GPXException as exc:
        raise InputError(f"Malformed GPX ({source_name}): {exc}") from exc
    except ET.ParseError as exc:
        raise InputError(f"Malformed XML ({source_name}): {exc}") from exc

    # Flatten tracks
    tracks: list[tuple[RawPoint, ...]] = []
    for t_idx, track in enumerate(gpx.tracks):
        flat: list[RawPoint] = []
        for seg in track.segments:
            for p in seg.points:
                raw = _parse_raw_point(p, t_idx, len(flat))
                if raw is not None:
                    flat.append(raw)
        if flat:
            tracks.append(tuple(flat))

    # Fallback to routes if no tracks
    routes: list[tuple[RawPoint, ...]] = []
    if not tracks and gpx.routes:
        log.warning("No valid <trk> points; falling back to <rte> routes")
        for r_idx, route in enumerate(gpx.routes):
            flat = []
            for p in route.points:
                raw = _parse_raw_point(p, r_idx, len(flat))
                if raw is not None:
                    flat.append(raw)
            if flat:
                routes.append(tuple(flat))
        if not routes:
            raise InputError(f"No valid points in routes of {source_name}")

    if not tracks and not routes:
        raise InputError(f"No valid points in GPX ({source_name})")

    # Waypoints
    waypoints: list[Waypoint] = []
    for w_idx, wpt in enumerate(gpx.waypoints):
        waypoint = _parse_waypoint(wpt, w_idx)
        if waypoint is not None:
            waypoints.append(waypoint)

    return GpxData(
        source_name=source_name,
        tracks=tuple(tracks),
        waypoints=tuple(waypoints),
        routes=tuple(routes),
    )


def _parse_raw_point(p, track_idx: int, index: int) -> Optional[RawPoint]:
    lat = getattr(p, "latitude", None)
    lon = getattr(p, "longitude", None)
    if lat is None or lon is None:
        log.warning("Skipping point %d (track %d): missing lat/lon", index, track_idx)
        return None
    try:
        lat = float(lat)
        lon = float(lon)
    except (TypeError, ValueError):
        log.warning("Skipping point %d (track %d): invalid lat/lon", index, track_idx)
        return None
    if not (math.isfinite(lat) and math.isfinite(lon)) or abs(lat) > 90 or abs(lon) > 180:
        log.warning("Skipping point %d: out-of-range (lat=%s, lon=%s)", index, lat, lon)
        return None

    ele = None
    try:
        if getattr(p, "elevation", None) is not None:
            ele = float(p.elevation)
    except (TypeError, ValueError):
        pass

    speed = None
    try:
        if getattr(p, "speed", None) is not None:
            speed = float(p.speed)
    except (TypeError, ValueError):
        pass

    course = None
    try:
        if getattr(p, "course", None) is not None:
            course = float(p.course)
    except (TypeError, ValueError):
        pass

    fix = None
    try:
        raw_fix = getattr(p, "type_of_gpx_fix", None)
        if raw_fix is not None:
            fix = str(raw_fix)
    except (TypeError, ValueError):
        pass

    hdop = None
    try:
        raw_hdop = getattr(p, "horizontal_dilution", None)
        if raw_hdop is not None:
            hdop = float(raw_hdop)
    except (TypeError, ValueError):
        pass

    time_val: Optional[datetime] = None
    try:
        raw_time = getattr(p, "time", None)
        if raw_time is not None:
            time_val = raw_time if isinstance(raw_time, datetime) else None
    except (TypeError, ValueError):
        pass

    return RawPoint(
        lat=lat,
        lon=lon,
        ele=ele,
        speed_mps=speed,
        course_deg=course,
        fix=fix,
        hdop=hdop,
        time=time_val,
    )


def _infer_waypoint_type(name: str, comment: Optional[str]) -> WaypointType:
    for token in (name, comment or ""):
        prefix = token.strip().split()[0] if token.strip() else ""
        # Match e.g. "WPV 12" -> "PV"? No — tokens start with the full code.
        code = prefix[:3].upper() if len(prefix) >= 3 else prefix.upper()
        if code in _WAYPOINT_PREFIX_MAP:
            return _WAYPOINT_PREFIX_MAP[code]
    return WaypointType.WPV


def _parse_waypoint(w, index: int) -> Optional[Waypoint]:
    lat = getattr(w, "latitude", None)
    lon = getattr(w, "longitude", None)
    if lat is None or lon is None:
        log.warning("Skipping waypoint %d: missing lat/lon", index)
        return None
    try:
        lat = float(lat)
        lon = float(lon)
    except (TypeError, ValueError):
        log.warning("Skipping waypoint %d: invalid lat/lon", index)
        return None
    if not (math.isfinite(lat) and math.isfinite(lon)) or abs(lat) > 90 or abs(lon) > 180:
        log.warning("Skipping waypoint %d: out-of-range (lat=%s, lon=%s)", index, lat, lon)
        return None

    ele = None
    try:
        if getattr(w, "elevation", None) is not None:
            ele = float(w.elevation)
    except (TypeError, ValueError):
        pass

    name = getattr(w, "name", None) or ""
    comment = getattr(w, "comment", None)
    if not comment:
        comment = getattr(w, "description", None)

    wp_type = _infer_waypoint_type(name, comment)
    open_radius_m, validate_radius_m = default_waypoint_radii(wp_type)

    return Waypoint(
        name=name,
        lat=lat,
        lon=lon,
        wp_type=wp_type,
        number=str(index + 1),
        ele=ele,
        comment=comment,
        open_radius_m=open_radius_m,
        validate_radius_m=validate_radius_m,
    )
