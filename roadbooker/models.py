"""Frozen dataclasses & enums for roadbooker. Stdlib only."""

from dataclasses import dataclass
from datetime import datetime
from enum import Enum
from typing import Optional


class WaypointType(str, Enum):
    WPV = "V"   # Visible (200 m)
    WPE = "E"   # Eclipse (200 m)
    WPM = "M"   # Masked (200 m)
    WPS = "S"   # Security (90 m, mandatory for Danger 3)
    WPC = "C"   # Control (300 m)
    WPN = "N"   # Navigation


def default_waypoint_radii(wp_type: WaypointType) -> tuple[float, float]:
    """Return (open_radius_m, validate_radius_m) per FIM 2020/2022."""
    return {
        WaypointType.WPS: (800.0, 90.0),
        WaypointType.WPM: (800.0, 200.0),
        WaypointType.WPE: (3000.0, 200.0),
        WaypointType.WPV: (800.0, 200.0),
        WaypointType.WPC: (800.0, 300.0),
        WaypointType.WPN: (800.0, 200.0),
    }[wp_type]


class DangerLevel(int, Enum):
    NONE = 0
    DANGER_1 = 1   # !
    DANGER_2 = 2   # !!
    DANGER_3 = 3   # !!! (red frame all 3 boxes + WPS)


class TrackSurfaceKind(str, Enum):
    ROAD = "road"           # Solid blue track line
    TRACK = "track"         # Solid blue track line (piste)
    OFF_TRACK = "off_track" # Broken/dashed blue track line (FIM 2020 Art. 80.11.5)


class ElementKind(str, Enum):
    START = "start"
    FINISH = "finish"
    CURVE = "curve"
    HAZARD = "hazard"
    WAYPOINT = "waypoint"
    SPEED_ZONE = "speed_zone"
    CP = "cp"
    NOTE = "note"


@dataclass(frozen=True)
class RawPoint:
    lat: float
    lon: float
    ele: Optional[float] = None
    speed_mps: Optional[float] = None
    course_deg: Optional[float] = None
    fix: Optional[str] = None
    hdop: Optional[float] = None
    time: Optional[datetime] = None


@dataclass(frozen=True)
class TulipBranch:
    angle_deg: float
    surface_kind: TrackSurfaceKind = TrackSurfaceKind.TRACK
    is_taken: bool = False


@dataclass(frozen=True)
class LandmarkHint:
    kind: str
    side: str = "ON"
    dist_m: float = 0.0
    name: Optional[str] = None
    lat: Optional[float] = None
    lon: Optional[float] = None


@dataclass(frozen=True)
class Waypoint:
    name: str
    lat: float
    lon: float
    wp_type: WaypointType = WaypointType.WPV
    number: str = ""                 # Chronological: "1", "2", or "2.1"
    ele: Optional[float] = None
    comment: Optional[str] = None
    open_radius_m: Optional[float] = None
    validate_radius_m: Optional[float] = None


@dataclass(frozen=True)
class GpxData:
    source_name: str
    tracks: tuple[tuple[RawPoint, ...], ...]
    waypoints: tuple[Waypoint, ...]
    routes: tuple[tuple[RawPoint, ...], ...]


@dataclass(frozen=True)
class OsmContext:
    highway: Optional[str] = None
    surface: Optional[str] = None
    name: Optional[str] = None
    ref: Optional[str] = None
    hazards: tuple[str, ...] = ()
    notes: tuple[str, ...] = ()
    tracktype: Optional[str] = None
    maxspeed_kph: Optional[int] = None
    branch_bearings: tuple[tuple[float, TrackSurfaceKind], ...] = ()
    landmarks: tuple[LandmarkHint, ...] = ()


@dataclass(frozen=True)
class TrackPoint:
    lat: float
    lon: float
    ele: Optional[float]
    cum_km: float                    # Monotonically non-decreasing from 0.0
    seg_km: float                    # Distance from previous point (0.0 for index 0)
    bearing_deg: float               # Outgoing bearing in [0.0, 360.0)
    heading_delta_deg: float         # Signed turn angle in [-180.0, 180.0]
    surface_kind: TrackSurfaceKind = TrackSurfaceKind.TRACK
    osm: Optional[OsmContext] = None


@dataclass(frozen=True)
class StageImagery:
    bounds: tuple[float, float, float, float]   # (min_lat, min_lon, max_lat, max_lon)
    image_path: str
    ai_notes: tuple[str, ...] = ()
    ai_confidence: float = 0.0
    source: str = "esri"


@dataclass(frozen=True)
class Stage:
    index: int                       # 1-based stage index
    name: str                        # e.g. "STAGE 1"
    selection: Optional[str]
    distance_km: float               # Total stage distance (== points[-1].cum_km)
    ss_km: float                     # Selective section distance (defaults to distance_km)
    points: tuple[TrackPoint, ...]
    waypoints: tuple[Waypoint, ...] = ()
    osm_available: bool = False
    imagery: Optional[StageImagery] = None


@dataclass(frozen=True)
class RoadbookElement:
    kind: ElementKind
    cum_km: float
    rel_km: float                    # Distance since previous element
    lat: float
    lon: float
    symbol_key: str
    bearing_deg: Optional[int] = None
    surface_kind: TrackSurfaceKind = TrackSurfaceKind.TRACK
    danger: DangerLevel = DangerLevel.NONE
    waypoint: Optional[Waypoint] = None
    speed_limit_kph: Optional[int] = None
    is_cp: bool = False
    annotations: tuple[str, ...] = ()
    tulip_branches: tuple[TulipBranch, ...] = ()
    landmarks: tuple[LandmarkHint, ...] = ()


@dataclass(frozen=True)
class BoxRect:
    x: float   # mm
    y: float   # mm
    w: float   # mm
    h: float   # mm


@dataclass(frozen=True)
class RoadbookRow:
    marginal_number: int
    cum_km_display: str
    rel_km_display: str
    element: RoadbookElement
    short_next_arrow: bool
    short_prev_highlight: bool
    distance_box: BoxRect
    diagram_box: BoxRect
    description_box: BoxRect


@dataclass(frozen=True)
class RoadbookPage:
    page_number: int
    total_pages: int
    stage_index: int
    stage_name: str
    stage_distance_display: str
    ss_display: str
    rows: tuple[RoadbookRow, ...]
    footer_cum_display: str
    footer_rel_display: str
    footer_marginal: int
    imagery: Optional[StageImagery] = None
