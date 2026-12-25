"""OSM data enrichment (Layer 2). Optional; no-op when disabled or unavailable."""

import hashlib
import json
import logging
import math
import re
import urllib.error
import urllib.parse
import urllib.request
from dataclasses import replace
from pathlib import Path
from typing import Iterator, Protocol

from roadbooker.config import RoadbookConfig
from roadbooker.errors import OsmError
from roadbooker.geometry import bearing_deg, haversine_km, heading_delta_deg
from roadbooker.models import LandmarkHint, OsmContext, Stage, TrackPoint, TrackSurfaceKind

log = logging.getLogger(__name__)

_KEEP_HIGHWAYS = {
    "primary",
    "secondary",
    "tertiary",
    "unclassified",
    "residential",
    "track",
    "path",
    "bridleway",
    "cycleway",
    "footway",
}
_ROAD_HIGHWAYS = {"primary", "secondary", "tertiary", "unclassified", "residential"}
_TRACK_HIGHWAYS = {"track", "cycleway"}
_KEEP_KEYS = {
    "highway",
    "natural",
    "historic",
    "tourism",
    "emergency",
    "traffic",
    "barrier",
    "ford",
    "bridge",
    "surface",
    "tracktype",
    "maxspeed",
    "building",
    "landuse",
    "waterway",
    "power",
    "railway",
    "amenity",
    "place",
}
_LANDMARK_PRIORITY = {
    "FORD": 100,
    "BRIDGE": 95,
    "GATE": 92,
    "GRID": 90,
    "RAILWAY": 88,
    "FUEL": 85,
    "CHURCH": 80,
    "VILLAGE": 78,
    "RUINS": 75,
    "POWERLINE": 70,
    "TOWER": 68,
    "WATER": 65,
    "SPRING": 64,
    "PEAK": 62,
    "QUARRY": 60,
    "MONUMENT": 58,
    "CEMETERY": 55,
    "CAMP": 52,
    "HUT": 50,
    "CLIFF": 48,
    "BUILDING": 40,
    "FOREST": 35,
    "TREE": 30,
    "FENCE": 25,
}
_WIDE_LANDMARK_KINDS = {"VILLAGE", "PEAK", "FUEL", "CHURCH"}
_MAXSPEED_RE = re.compile(r"\d+")


def _classify_landmark(tags: dict) -> str | None:
    """Map OSM tags to a normalized navigation landmark kind."""
    if tags.get("ford") == "yes":
        return "FORD"
    if tags.get("bridge") == "yes":
        return "BRIDGE"
    barrier = tags.get("barrier")
    if barrier in ("gate", "lift_gate"):
        return "GATE"
    if barrier == "cattle_grid":
        return "GRID"
    if barrier in ("fence", "wall"):
        return "FENCE"
    amenity = tags.get("amenity")
    if amenity == "fuel":
        return "FUEL"
    if amenity == "place_of_worship":
        return "CHURCH"
    if amenity == "drinking_water":
        return "SPRING"
    if amenity == "shelter":
        return "HUT"
    railway = tags.get("railway")
    if railway in ("rail", "narrow_gauge"):
        return "RAILWAY"
    power = tags.get("power")
    if power == "tower":
        return "TOWER"
    if power in ("line", "minor_line"):
        return "POWERLINE"
    historic = tags.get("historic")
    if historic in ("ruins", "castle", "bunker") or tags.get("building") == "ruins":
        return "RUINS"
    if historic in ("monument", "memorial"):
        return "MONUMENT"
    tourism = tags.get("tourism")
    if tourism == "camp_site":
        return "CAMP"
    if tourism == "alpine_hut":
        return "HUT"
    place = tags.get("place")
    if place in ("village", "hamlet", "town"):
        return "VILLAGE"
    waterway = tags.get("waterway")
    natural = tags.get("natural")
    if waterway in ("river", "stream", "canal") or natural == "water":
        return "WATER"
    if natural == "spring":
        return "SPRING"
    if natural == "peak":
        return "PEAK"
    if natural in ("cliff", "bare_rock", "rock"):
        return "CLIFF"
    landuse = tags.get("landuse")
    if landuse == "quarry":
        return "QUARRY"
    if landuse == "cemetery":
        return "CEMETERY"
    if landuse == "forest" or natural == "wood":
        return "FOREST"
    if natural == "tree":
        return "TREE"
    building = tags.get("building")
    if building and building != "no":
        return "BUILDING"
    return None


class OsmProvider(Protocol):
    def fetch_bbox(
        self, min_lon: float, min_lat: float, max_lon: float, max_lat: float
    ) -> list[dict]:
        """Return raw OSM features (dicts with lat/lon) in the bounding box."""
        ...


class NullOsmProvider:
    """No-op provider used with --no-osm or offline tests."""

    def fetch_bbox(
        self, min_lon: float, min_lat: float, max_lon: float, max_lat: float
    ) -> list[dict]:
        return []


def _normalize_osmapi_records(records: list[dict]) -> list[dict]:
    """Convert raw osmapi.Map() records ({type, data}) into flat feature dicts."""
    node_coords: dict[int, tuple[float, float]] = {}
    for rec in records:
        if rec.get("type") == "node":
            data = rec.get("data") or {}
            nid = data.get("id")
            lat = data.get("lat")
            lon = data.get("lon")
            if nid is not None and lat is not None and lon is not None:
                node_coords[nid] = (float(lat), float(lon))

    flat: list[dict] = []
    for rec in records:
        rec_type = rec.get("type")
        data = rec.get("data")
        if not isinstance(data, dict):
            continue
        tags = data.get("tag")
        if not isinstance(tags, dict) or not tags:
            continue

        lat: float | None = None
        lon: float | None = None
        if rec_type == "node":
            if data.get("lat") is not None and data.get("lon") is not None:
                lat = float(data["lat"])
                lon = float(data["lon"])
        elif rec_type == "way":
            coords = [node_coords[nid] for nid in data.get("nd", ()) if nid in node_coords]
            if coords:
                lat = sum(c[0] for c in coords) / len(coords)
                lon = sum(c[1] for c in coords) / len(coords)

        if lat is None or lon is None:
            continue

        feature: dict = {"lat": lat, "lon": lon}
        feature.update(tags)
        flat.append(feature)
    return flat


class OsmapiProvider:
    """Wrapper around osmapi.OsmApi().Map(...); raises OsmError on failure."""

    def fetch_bbox(
        self, min_lon: float, min_lat: float, max_lon: float, max_lat: float
    ) -> list[dict]:
        # Lazy import so --no-osm works even if osmapi is not installed.
        try:
            import osmapi  # type: ignore[import-not-found]
        except ImportError as exc:
            raise OsmError(f"osmapi is not installed: {exc}") from exc
        try:
            bounds_deg2 = (max_lon - min_lon) * (max_lat - min_lat)
            if bounds_deg2 > 0.25:
                raise OsmError(f"bbox too large (> 0.25 deg²: {bounds_deg2:.4f} deg²)")
            api = osmapi.OsmApi()
            records = api.Map(min_lon, min_lat, max_lon, max_lat)
        except OsmError:
            raise
        except Exception as exc:
            raise OsmError(f"OSM query failed: {exc}") from exc
        if not isinstance(records, list):
            raise OsmError("OSM query returned unexpected payload")
        return _normalize_osmapi_records(records)


def _parse_maxspeed_kph(raw: object, highway: str | None) -> int | None:
    if raw is not None:
        m = _MAXSPEED_RE.search(str(raw))
        if m:
            try:
                val = int(m.group(0))
                if 5 <= val <= 200:
                    return val
            except ValueError:
                pass
    if highway == "residential":
        return 30
    return None


def _dedupe_branches(
    branches: list[tuple[float, TrackSurfaceKind]], min_sep_deg: float = 12.0
) -> tuple[tuple[float, TrackSurfaceKind], ...]:
    """Deduplicate outgoing bearings within min_sep_deg (ROAD > TRACK > OFF_TRACK)."""
    priority = {
        TrackSurfaceKind.ROAD: 3,
        TrackSurfaceKind.TRACK: 2,
        TrackSurfaceKind.OFF_TRACK: 1,
    }
    ordered = sorted(branches, key=lambda item: -priority[item[1]])
    kept: list[tuple[float, TrackSurfaceKind]] = []
    for brg, surf in ordered:
        if any(abs(heading_delta_deg(existing_brg, brg)) < min_sep_deg for existing_brg, _ in kept):
            continue
        kept.append((brg % 360.0, surf))
    kept.sort(key=lambda item: item[0])
    return tuple(kept)


def _extract_osm_graph(overpass_data: dict) -> list[dict]:
    """Parse Overpass JSON into flat features plus junction topology records."""
    elements = overpass_data.get("elements")
    if not isinstance(elements, list):
        return []

    node_coords: dict[int, tuple[float, float]] = {}
    node_tags: dict[int, dict] = {}
    for el in elements:
        if not isinstance(el, dict) or el.get("type") != "node":
            continue
        nid = el.get("id")
        lat = el.get("lat")
        lon = el.get("lon")
        if nid is None or lat is None or lon is None:
            continue
        try:
            node_coords[int(nid)] = (float(lat), float(lon))
        except (TypeError, ValueError):
            continue
        tags = el.get("tags")
        if isinstance(tags, dict) and tags:
            node_tags[int(nid)] = tags

    features: list[dict] = []

    # Tagged POIs / barriers / fords / landmarks (nodes + ways/relations with `center`)
    for el in elements:
        if not isinstance(el, dict):
            continue
        tags = el.get("tags")
        if not isinstance(tags, dict) or not tags:
            continue
        el_type = el.get("type")
        if el_type == "node":
            lat_raw, lon_raw = el.get("lat"), el.get("lon")
        elif el_type in ("way", "relation") and isinstance(el.get("center"), dict):
            lat_raw = el["center"].get("lat")
            lon_raw = el["center"].get("lon")
        else:
            continue
        if lat_raw is None or lon_raw is None:
            continue
        try:
            lat, lon = float(lat_raw), float(lon_raw)
        except (TypeError, ValueError):
            continue

        hazards: list[str] = []
        notes: list[str] = []
        barrier = tags.get("barrier")
        if barrier in ("gate", "lift_gate"):
            hazards.append("GATE")
        elif barrier == "cattle_grid":
            hazards.append("GRID")
        if tags.get("ford") == "yes":
            hazards.append("FORD")
        if tags.get("bridge") == "yes":
            notes.append("BRIDGE")

        lm_kind = _classify_landmark(tags)
        if lm_kind is not None and tags.get("highway") is None:
            features.append(
                {
                    "lat": lat,
                    "lon": lon,
                    "is_landmark": True,
                    "landmark_kind": lm_kind,
                    "name": tags.get("name"),
                    "hazards": tuple(hazards),
                    "notes": tuple(notes),
                }
            )
            continue

        if el_type == "node" and (hazards or notes or any(k in _KEEP_KEYS for k in tags)):
            feat: dict = {
                "lat": lat,
                "lon": lon,
                "hazards": tuple(hazards),
                "notes": tuple(notes),
            }
            feat.update({k: v for k, v in tags.items() if k in _KEEP_KEYS or k in ("name", "ref")})
            features.append(feat)

    # Track incident branches at each node: nid -> list of (way_id, bearing, surface, tags)
    incident: dict[int, list[tuple[int, float, TrackSurfaceKind, dict]]] = {}

    for el in elements:
        if not isinstance(el, dict) or el.get("type") != "way":
            continue
        tags = el.get("tags")
        if not isinstance(tags, dict):
            continue
        highway = tags.get("highway")
        if highway not in _KEEP_HIGHWAYS:
            continue
        nodes = el.get("nodes")
        if not isinstance(nodes, list) or len(nodes) < 2:
            continue
        wid = int(el.get("id", 0))
        tracktype = tags.get("tracktype")
        surf_kind = _surface_kind_for(highway, tracktype)
        hazards_list: list[str] = []
        notes_list: list[str] = []
        if tags.get("ford") == "yes":
            hazards_list.append("FORD")
        if tags.get("bridge") == "yes":
            notes_list.append("BRIDGE")
        if tracktype in {"grade4", "grade5"}:
            notes_list.append("ROUGH")
        maxspeed_kph = _parse_maxspeed_kph(tags.get("maxspeed"), highway)

        way_meta = {
            "highway": highway,
            "surface": tags.get("surface"),
            "tracktype": tracktype,
            "maxspeed_kph": maxspeed_kph,
            "name": tags.get("name"),
            "ref": tags.get("ref"),
            "hazards": tuple(hazards_list),
            "notes": tuple(notes_list),
        }

        coords: list[tuple[int, float, float]] = []
        for raw_nid in nodes:
            try:
                nid = int(raw_nid)
            except (TypeError, ValueError):
                continue
            coord = node_coords.get(nid)
            if coord is not None:
                coords.append((nid, coord[0], coord[1]))
        if len(coords) < 2:
            continue

        # Emit segment features so point-to-segment snapping works accurately
        for i in range(len(coords) - 1):
            n1, lat1, lon1 = coords[i]
            n2, lat2, lon2 = coords[i + 1]
            if lat1 == lat2 and lon1 == lon2:
                continue
            b_fwd = bearing_deg(lat1, lon1, lat2, lon2)
            b_rev = bearing_deg(lat2, lon2, lat1, lon1)
            seg_feat = {
                "lat": (lat1 + lat2) / 2.0,
                "lon": (lon1 + lon2) / 2.0,
                "seg": (lat1, lon1, lat2, lon2),
                "seg_bearing": b_fwd,
            }
            seg_feat.update(way_meta)
            features.append(seg_feat)
            incident.setdefault(n1, []).append((wid, b_fwd, surf_kind, way_meta))
            incident.setdefault(n2, []).append((wid, b_rev, surf_kind, way_meta))

    # Build junction records for nodes with >= 3 incident branches
    # or >= 2 distinct way IDs meeting at meaningfully different bearings (> 15 deg).
    for nid, entries in incident.items():
        lat, lon = node_coords[nid]
        distinct_ways = {e[0] for e in entries}
        raw_branches = [(e[1], e[2]) for e in entries]
        deduped = _dedupe_branches(raw_branches, min_sep_deg=12.0)

        is_junction = len(entries) >= 3
        if not is_junction and len(distinct_ways) >= 2 and len(deduped) >= 2:
            # Check whether the two bearings differ from a straight continuation (> 15 deg)
            b0, b1 = deduped[0][0], deduped[1][0]
            turn_from_straight = abs(abs(heading_delta_deg(b0, b1)) - 180.0)
            if turn_from_straight > 15.0:
                is_junction = True

        if not is_junction or len(deduped) < 2:
            continue

        # Pick primary metadata (prefer highest-priority surface way)
        priority = {
            TrackSurfaceKind.ROAD: 3,
            TrackSurfaceKind.TRACK: 2,
            TrackSurfaceKind.OFF_TRACK: 1,
        }
        primary_meta = max(entries, key=lambda e: priority[e[2]])[3]
        jfeat = {
            "lat": lat,
            "lon": lon,
            "is_junction": True,
            "branch_bearings": deduped,
        }
        jfeat.update(primary_meta)
        features.append(jfeat)

    return features


class OverpassProvider:
    """Queries OpenStreetMap Overpass API with stdlib HTTP + disk caching."""

    def __init__(
        self,
        cache_dir: str | Path = "./cache/osm",
        url: str = "https://overpass-api.de/api/interpreter",
        timeout_s: float = 20.0,
    ) -> None:
        self.cache_dir = Path(cache_dir)
        self.url = url
        self.timeout_s = timeout_s

    def _cache_path(
        self, min_lon: float, min_lat: float, max_lon: float, max_lat: float
    ) -> Path:
        payload = (
            f"{self.url}|{min_lat:.4f},{min_lon:.4f},{max_lat:.4f},{max_lon:.4f}"
        )
        key = hashlib.sha256(payload.encode("utf-8")).hexdigest()
        return self.cache_dir / f"{key}.json"

    def fetch_bbox(
        self, min_lon: float, min_lat: float, max_lon: float, max_lat: float
    ) -> list[dict]:
        cache_file = self._cache_path(min_lon, min_lat, max_lon, max_lat)
        if cache_file.exists():
            try:
                data = json.loads(cache_file.read_text(encoding="utf-8"))
                return _extract_osm_graph(data)
            except (OSError, json.JSONDecodeError, ValueError) as exc:
                log.warning("Ignoring corrupt OSM cache %s: %s", cache_file, exc)

        query = (
            f"[out:json][timeout:{int(max(5, self.timeout_s))}];"
            "("
            f'way["highway"]({min_lat:.6f},{min_lon:.6f},{max_lat:.6f},{max_lon:.6f});'
            "node(w);"
            f'node["barrier"~"gate|cattle_grid"]'
            f"({min_lat:.6f},{min_lon:.6f},{max_lat:.6f},{max_lon:.6f});"
            f'node["ford"="yes"]({min_lat:.6f},{min_lon:.6f},{max_lat:.6f},{max_lon:.6f});'
            ");"
            "out body;"
        )
        body = urllib.parse.urlencode({"data": query}).encode("utf-8")
        req = urllib.request.Request(
            self.url,
            data=body,
            headers={"User-Agent": "roadbooker/0.1 (FIM rally roadbook generator)"},
            method="POST",
        )
        try:
            with urllib.request.urlopen(req, timeout=self.timeout_s) as resp:
                raw_text = resp.read().decode("utf-8")
            data = json.loads(raw_text)
        except (
            urllib.error.URLError,
            TimeoutError,
            OSError,
            ValueError,
            json.JSONDecodeError,
        ) as exc:
            raise OsmError(f"Overpass query failed: {exc}") from exc

        if not isinstance(data, dict) or "elements" not in data:
            raise OsmError("Overpass query returned unexpected payload")

        try:
            self.cache_dir.mkdir(parents=True, exist_ok=True)
            cache_file.write_text(raw_text, encoding="utf-8")
        except OSError as exc:
            log.warning("Failed to write OSM cache %s: %s", cache_file, exc)

        features = _extract_osm_graph(data)
        features.extend(self._fetch_landmarks_bbox(min_lon, min_lat, max_lon, max_lat))
        return features

    def _fetch_landmarks_query(self, cache_file: Path, query: str) -> list[dict]:
        """Execute a cached Overpass landmarks query; degrades to [] on failure."""
        if cache_file.exists():
            try:
                data = json.loads(cache_file.read_text(encoding="utf-8"))
                return _extract_osm_graph(data)
            except (OSError, json.JSONDecodeError, ValueError) as exc:
                log.warning("Ignoring corrupt OSM landmark cache %s: %s", cache_file, exc)

        body = urllib.parse.urlencode({"data": query}).encode("utf-8")
        req = urllib.request.Request(
            self.url,
            data=body,
            headers={"User-Agent": "roadbooker/0.1 (FIM rally roadbook generator)"},
            method="POST",
        )
        try:
            with urllib.request.urlopen(req, timeout=max(30.0, self.timeout_s)) as resp:
                raw_text = resp.read().decode("utf-8")
            data = json.loads(raw_text)
            if not isinstance(data, dict) or "elements" not in data:
                return []
            try:
                self.cache_dir.mkdir(parents=True, exist_ok=True)
                cache_file.write_text(raw_text, encoding="utf-8")
            except OSError as exc:
                log.warning("Failed to write OSM landmark cache %s: %s", cache_file, exc)
            return _extract_osm_graph(data)
        except Exception as exc:
            log.warning("OSM landmarks unavailable (continuing with roads): %s", exc)
            return []

    def _fetch_landmarks_bbox(
        self, min_lon: float, min_lat: float, max_lon: float, max_lat: float
    ) -> list[dict]:
        payload = f"{self.url}|lm_bbox|{min_lat:.4f},{min_lon:.4f},{max_lat:.4f},{max_lon:.4f}"
        key = hashlib.sha256(payload.encode("utf-8")).hexdigest()
        cache_file = self.cache_dir / f"landmarks_{key}.json"
        b = f"{min_lat:.6f},{min_lon:.6f},{max_lat:.6f},{max_lon:.6f}"
        query = (
            "[out:json][timeout:25];("
            f'nwr["building"]({b});'
            f'nwr["natural"~"tree|wood|water|peak|cliff|spring|rock|bare_rock"]({b});'
            f'nwr["landuse"~"forest|quarry|cemetery"]({b});'
            f'nwr["waterway"~"river|stream|canal"]({b});'
            f'nwr["power"~"line|minor_line|tower"]({b});'
            f'nwr["railway"~"rail|narrow_gauge"]({b});'
            f'nwr["barrier"~"gate|lift_gate|cattle_grid|fence|wall"]({b});'
            f'nwr["ford"="yes"]({b});'
            f'nwr["amenity"~"fuel|place_of_worship|drinking_water|shelter"]({b});'
            f'nwr["historic"~"ruins|monument|memorial|bunker|castle"]({b});'
            f'nwr["tourism"~"camp_site|alpine_hut|viewpoint"]({b});'
            f'node["place"~"village|hamlet|town"]({b});'
            ");out center qt;"
        )
        return self._fetch_landmarks_query(cache_file, query)

    def _fetch_landmarks_corridor(self, coords: str) -> list[dict]:
        payload = f"{self.url}|lm_corridor|{coords}"
        key = hashlib.sha256(payload.encode("utf-8")).hexdigest()
        cache_file = self.cache_dir / f"landmarks_{key}.json"
        query = (
            "[out:json][timeout:30];("
            f'nwr["building"](around:120,{coords});'
            f'nwr["natural"~"tree|wood|water|peak|cliff|spring|rock|bare_rock"]'
            f"(around:180,{coords});"
            f'nwr["landuse"~"forest|quarry|cemetery"](around:180,{coords});'
            f'nwr["waterway"~"river|stream|canal"](around:120,{coords});'
            f'nwr["power"~"line|minor_line|tower"](around:150,{coords});'
            f'nwr["railway"~"rail|narrow_gauge"](around:150,{coords});'
            f'nwr["barrier"~"gate|lift_gate|cattle_grid|fence|wall"](around:120,{coords});'
            f'nwr["ford"="yes"](around:150,{coords});'
            f'nwr["amenity"~"fuel|place_of_worship|drinking_water|shelter"](around:250,{coords});'
            f'nwr["historic"~"ruins|monument|memorial|bunker|castle"](around:250,{coords});'
            f'nwr["tourism"~"camp_site|alpine_hut|viewpoint"](around:250,{coords});'
            f'node["place"~"village|hamlet|town"](around:400,{coords});'
            ");out center qt;"
        )
        return self._fetch_landmarks_query(cache_file, query)

    def fetch_corridor(
        self, points: list[tuple[float, float]], radius_m: float = 250.0
    ) -> list[dict]:
        """Fetch OSM features along a corridor around sampled track points."""
        if not points:
            return []
        max_samples = 120
        if len(points) > max_samples:
            step = (len(points) - 1) / (max_samples - 1)
            indices = sorted({round(i * step) for i in range(max_samples)})
            sampled = [points[i] for i in indices]
        else:
            sampled = list(points)

        coords = ",".join(f"{lat:.5f},{lon:.5f}" for lat, lon in sampled)
        payload = f"{self.url}|corridor|{int(radius_m)}|{coords}"
        key = hashlib.sha256(payload.encode("utf-8")).hexdigest()
        cache_file = self.cache_dir / f"{key}.json"
        if cache_file.exists():
            try:
                data = json.loads(cache_file.read_text(encoding="utf-8"))
                features = _extract_osm_graph(data)
                features.extend(self._fetch_landmarks_corridor(coords))
                return features
            except (OSError, json.JSONDecodeError, ValueError) as exc:
                log.warning("Ignoring corrupt OSM cache %s: %s", cache_file, exc)

        query = (
            f"[out:json][timeout:{int(max(25, self.timeout_s))}];"
            "("
            f'way["highway"](around:{int(radius_m)},{coords});'
            "node(w);"
            f'node["barrier"~"gate|cattle_grid"](around:150,{coords});'
            f'node["ford"="yes"](around:150,{coords});'
            ");"
            "out body;"
        )
        body = urllib.parse.urlencode({"data": query}).encode("utf-8")
        req = urllib.request.Request(
            self.url,
            data=body,
            headers={"User-Agent": "roadbooker/0.1 (FIM rally roadbook generator)"},
            method="POST",
        )
        try:
            with urllib.request.urlopen(req, timeout=max(30.0, self.timeout_s)) as resp:
                raw_text = resp.read().decode("utf-8")
            data = json.loads(raw_text)
        except (
            urllib.error.URLError,
            TimeoutError,
            OSError,
            ValueError,
            json.JSONDecodeError,
        ) as exc:
            raise OsmError(f"Overpass corridor query failed: {exc}") from exc

        if not isinstance(data, dict) or "elements" not in data:
            raise OsmError("Overpass corridor query returned unexpected payload")

        try:
            self.cache_dir.mkdir(parents=True, exist_ok=True)
            cache_file.write_text(raw_text, encoding="utf-8")
        except OSError as exc:
            log.warning("Failed to write OSM cache %s: %s", cache_file, exc)

        features = _extract_osm_graph(data)
        features.extend(self._fetch_landmarks_corridor(coords))
        return features


def _point_to_segment_m(
    plat: float, plon: float, lat1: float, lon1: float, lat2: float, lon2: float
) -> float:
    """Approximate perpendicular distance in meters from a point to a lat/lon segment."""
    cos_lat = math.cos(math.radians(plat))
    ax = (lon1 - plon) * 111320.0 * cos_lat
    ay = (lat1 - plat) * 111320.0
    bx = (lon2 - plon) * 111320.0 * cos_lat
    by = (lat2 - plat) * 111320.0
    dx = bx - ax
    dy = by - ay
    len_sq = dx * dx + dy * dy
    if len_sq == 0.0:
        return math.hypot(ax, ay)
    t = max(0.0, min(1.0, -(ax * dx + ay * dy) / len_sq))
    return math.hypot(ax + t * dx, ay + t * dy)


class _SpatialGrid:
    """Lightweight 2D grid bucket index for fast nearby OSM lookups."""

    def __init__(self, features: list[dict], cell_deg: float = 0.005) -> None:
        self.cell_deg = cell_deg
        self.buckets: dict[tuple[int, int], list[dict]] = {}
        for f in features:
            keys: set[tuple[int, int]] = set()
            seg = f.get("seg")
            if seg is not None:
                lat1, lon1, lat2, lon2 = seg
                keys.add(self._key(lat1, lon1))
                keys.add(self._key(lat2, lon2))
                keys.add(self._key((lat1 + lat2) / 2.0, (lon1 + lon2) / 2.0))
            else:
                keys.add(self._key(float(f["lat"]), float(f["lon"])))
            for k in keys:
                self.buckets.setdefault(k, []).append(f)

    def _key(self, lat: float, lon: float) -> tuple[int, int]:
        return (int(math.floor(lat / self.cell_deg)), int(math.floor(lon / self.cell_deg)))

    def query_nearby(self, lat: float, lon: float) -> Iterator[dict]:
        cy, cx = self._key(lat, lon)
        seen: set[int] = set()
        for dy in (-1, 0, 1):
            for dx in (-1, 0, 1):
                bucket = self.buckets.get((cy + dy, cx + dx))
                if not bucket:
                    continue
                for f in bucket:
                    fid = id(f)
                    if fid not in seen:
                        seen.add(fid)
                        yield f


def _smooth_surface_hysteresis(
    points: list[TrackPoint], min_run_m: float
) -> list[TrackPoint]:
    """Smooth brief surface flickers/OFF_TRACK GPS dropouts shorter than min_run_m."""
    if len(points) < 5 or min_run_m <= 0:
        return points

    # Build contiguous runs: (start_idx, end_idx, surface_kind)
    runs: list[tuple[int, int, TrackSurfaceKind]] = []
    start = 0
    for i in range(1, len(points)):
        if points[i].surface_kind != points[start].surface_kind:
            runs.append((start, i - 1, points[start].surface_kind))
            start = i
    runs.append((start, len(points) - 1, points[start].surface_kind))

    if len(runs) < 3:
        return points

    result = list(points)
    for r_idx in range(1, len(runs) - 1):
        rs, re_idx, r_kind = runs[r_idx]
        prev_s, prev_e, prev_kind = runs[r_idx - 1]
        _, _, next_kind = runs[r_idx + 1]
        run_len_m = (result[re_idx].cum_km - result[rs].cum_km) * 1000.0
        if run_len_m >= min_run_m:
            continue

        should_absorb = (prev_kind == next_kind) or (
            r_kind == TrackSurfaceKind.OFF_TRACK
            and prev_kind in (TrackSurfaceKind.ROAD, TrackSurfaceKind.TRACK)
        )
        if not should_absorb:
            continue

        donor = result[prev_e]
        donor_osm = donor.osm
        for i in range(rs, re_idx + 1):
            pt = result[i]
            if donor_osm is not None:
                cur_osm = pt.osm
                merged_osm = OsmContext(
                    highway=donor_osm.highway,
                    surface=donor_osm.surface,
                    name=donor_osm.name,
                    ref=donor_osm.ref,
                    hazards=cur_osm.hazards if cur_osm else (),
                    notes=cur_osm.notes if cur_osm else (),
                    tracktype=donor_osm.tracktype,
                    maxspeed_kph=donor_osm.maxspeed_kph,
                    branch_bearings=cur_osm.branch_bearings if cur_osm else (),
                    landmarks=cur_osm.landmarks if cur_osm else (),
                )
            else:
                merged_osm = pt.osm
            result[i] = replace(pt, surface_kind=prev_kind, osm=merged_osm)
        runs[r_idx] = (rs, re_idx, prev_kind)

    return result


def _track_bbox(stage: Stage, config: RoadbookConfig) -> tuple[float, float, float, float]:
    lats = [p.lat for p in stage.points]
    lons = [p.lon for p in stage.points]
    min_lat, max_lat = min(lats), max(lats)
    min_lon, max_lon = min(lons), max(lons)
    lat_span = max_lat - min_lat
    lon_span = max_lon - min_lon
    margin_lat = lat_span * config.osm_bbox_margin_ratio
    margin_lon = lon_span * config.osm_bbox_margin_ratio
    # Ensure a non-zero margin so a flat segment still produces a query window.
    margin_lat = max(margin_lat, 0.0005)
    margin_lon = max(margin_lon, 0.0005)
    return (
        min_lon - margin_lon,
        min_lat - margin_lat,
        max_lon + margin_lon,
        max_lat + margin_lat,
    )


def _kept_features(features: list[dict]) -> list[dict]:
    kept = []
    for f in features:
        if f.get("is_landmark"):
            if f.get("lat") is not None and f.get("lon") is not None:
                kept.append(f)
            continue
        keys = {k for k in f.keys() if k in _KEEP_KEYS}
        if not keys:
            continue
        highway = f.get("highway")
        if highway is not None and highway not in _KEEP_HIGHWAYS:
            continue
        if f.get("lat") is None or f.get("lon") is None:
            continue
        kept.append(f)
    return kept


def _surface_kind_for(highway: str | None, tracktype: str | None = None) -> TrackSurfaceKind:
    if tracktype in {"grade4", "grade5"}:
        return TrackSurfaceKind.OFF_TRACK
    if highway in _ROAD_HIGHWAYS:
        return TrackSurfaceKind.ROAD
    if highway in _TRACK_HIGHWAYS:
        return TrackSurfaceKind.TRACK
    return TrackSurfaceKind.OFF_TRACK


def enrich_stage(
    stage: Stage, provider: OsmProvider, config: RoadbookConfig
) -> Stage:
    """Attach nearest OSM context and junction topology to each track point. Never crashes."""
    if isinstance(provider, NullOsmProvider):
        return replace(stage, osm_available=False)
    try:
        min_lon, min_lat, max_lon, max_lat = _track_bbox(stage, config)
        bbox_area = (max_lon - min_lon) * (max_lat - min_lat)
        if bbox_area > 0.01 and hasattr(provider, "fetch_corridor"):
            features = provider.fetch_corridor([(p.lat, p.lon) for p in stage.points])
        else:
            features = provider.fetch_bbox(min_lon, min_lat, max_lon, max_lat)
    except OsmError as exc:
        log.warning("osm=unavailable: %s", exc)
        return replace(stage, osm_available=False)
    except Exception as exc:  # defensive: never crash the pipeline
        log.warning("osm=unavailable: %s", exc)
        return replace(stage, osm_available=False)

    if not isinstance(features, list):
        log.warning("osm=unavailable: unexpected feature payload")
        return replace(stage, osm_available=False)

    kept = _kept_features(features)
    road_features = [
        f
        for f in kept
        if not f.get("is_junction") and not f.get("is_landmark") and f.get("highway") is not None
    ]
    poi_features = [
        f
        for f in kept
        if not f.get("is_junction") and not f.get("is_landmark") and f.get("highway") is None
    ]
    landmark_features = [f for f in kept if f.get("is_landmark")]
    # Also include barrier/ford POIs as landmarks if not already marked
    for pf in poi_features:
        kind = _classify_landmark(pf)
        if kind is not None:
            landmark_features.append(
                {
                    "lat": pf["lat"],
                    "lon": pf["lon"],
                    "is_landmark": True,
                    "landmark_kind": kind,
                    "name": pf.get("name"),
                }
            )
    junction_features = [f for f in kept if f.get("branch_bearings")]

    road_grid = _SpatialGrid(road_features)
    poi_grid = _SpatialGrid(poi_features)
    landmark_grid = _SpatialGrid(landmark_features)
    junction_grid = _SpatialGrid(junction_features)

    radius_km = config.osm_search_radius_m / 1000.0
    snap_radius_m = config.osm_snap_radius_m
    junction_radius_km = config.osm_junction_radius_m / 1000.0
    landmark_radius_m = config.osm_landmark_radius_m
    poi_radius_km = 0.04  # 40 m for barrier=gate, ford=yes, etc.

    prev_surface_kind: TrackSurfaceKind | None = None
    prev_highway: str | None = None

    new_points: list[TrackPoint] = []
    for p in stage.points:
        best: dict | None = None
        best_score = float("inf")
        for f in road_grid.query_nearby(p.lat, p.lon):
            seg = f.get("seg")
            if seg is not None:
                dist_m = _point_to_segment_m(p.lat, p.lon, *seg)
                if dist_m > snap_radius_m:
                    continue
            else:
                dist_m = haversine_km(p.lat, p.lon, f["lat"], f["lon"]) * 1000.0
                if dist_m > config.osm_search_radius_m:
                    continue

            score = dist_m
            cand_hw = f.get("highway")
            cand_surf = _surface_kind_for(cand_hw, f.get("tracktype"))
            if prev_surface_kind is not None and cand_surf == prev_surface_kind:
                score -= 15.0
                if cand_hw == prev_highway:
                    score -= 5.0
            seg_brg = f.get("seg_bearing")
            if seg_brg is not None:
                diff_fwd = abs(heading_delta_deg(p.bearing_deg, float(seg_brg)))
                diff_rev = abs(heading_delta_deg(p.bearing_deg, (float(seg_brg) + 180.0) % 360.0))
                if min(diff_fwd, diff_rev) <= 35.0:
                    score -= 10.0

            if score < best_score:
                best_score = score
                best = f

        best_poi: dict | None = None
        best_pdist = float("inf")
        nearby_hazards: list[str] = []
        nearby_notes: list[str] = []
        for pf in poi_grid.query_nearby(p.lat, p.lon):
            d = haversine_km(p.lat, p.lon, pf["lat"], pf["lon"])
            if d <= radius_km and d < best_pdist:
                best_pdist = d
                best_poi = pf
            if d <= poi_radius_km:
                for h in pf.get("hazards", ()):
                    if h not in nearby_hazards:
                        nearby_hazards.append(h)
                for n in pf.get("notes", ()):
                    if n not in nearby_notes:
                        nearby_notes.append(n)

        best_junction: dict | None = None
        best_jdist = float("inf")
        for jf in junction_grid.query_nearby(p.lat, p.lon):
            d = haversine_km(p.lat, p.lon, jf["lat"], jf["lon"])
            if d <= junction_radius_km and d < best_jdist:
                best_jdist = d
                best_junction = jf

        # Nearby navigation landmarks (deduplicate by kind, keep closest, top 4)
        lm_by_kind: dict[str, LandmarkHint] = {}
        for lf in landmark_grid.query_nearby(p.lat, p.lon):
            kind = lf["landmark_kind"]
            max_r = max(landmark_radius_m, 350.0) if kind in _WIDE_LANDMARK_KINDS else (
                landmark_radius_m
            )
            dist_m = haversine_km(p.lat, p.lon, lf["lat"], lf["lon"]) * 1000.0
            if dist_m > max_r:
                continue
            prev_lm = lm_by_kind.get(kind)
            if prev_lm is None or dist_m < prev_lm.dist_m:
                lm_by_kind[kind] = LandmarkHint(
                    kind=kind,
                    side="ON",
                    dist_m=round(dist_m, 1),
                    name=lf.get("name"),
                    lat=float(lf["lat"]),
                    lon=float(lf["lon"]),
                )
        attached_landmarks = tuple(
            sorted(
                lm_by_kind.values(),
                key=lambda lm: (-_LANDMARK_PRIORITY.get(lm.kind, 10), lm.dist_m),
            )[:4]
        )

        # Prefer nearest road feature; fall back to POI or junction metadata only if absent
        if best is not None:
            meta_src = best
        elif best_junction is not None:
            meta_src = best_junction
        else:
            meta_src = best_poi

        if meta_src is None and not attached_landmarks:
            osm = None
            surface = TrackSurfaceKind.OFF_TRACK
        elif meta_src is None:
            osm = OsmContext(landmarks=attached_landmarks)
            surface = TrackSurfaceKind.OFF_TRACK
        else:
            highway = meta_src.get("highway")
            tracktype = meta_src.get("tracktype")
            branches: tuple[tuple[float, TrackSurfaceKind], ...] = ()
            if best_junction is not None:
                raw_branches = best_junction.get("branch_bearings", ())
                branches = tuple(
                    (float(brg), sk if isinstance(sk, TrackSurfaceKind) else TrackSurfaceKind(sk))
                    for brg, sk in raw_branches
                )
            merged_hazards = list(meta_src.get("hazards", ()))
            for h in nearby_hazards:
                if h not in merged_hazards:
                    merged_hazards.append(h)
            merged_notes = list(meta_src.get("notes", ()))
            for n in nearby_notes:
                if n not in merged_notes:
                    merged_notes.append(n)
            osm = OsmContext(
                highway=highway,
                surface=meta_src.get("surface"),
                name=meta_src.get("name"),
                ref=meta_src.get("ref"),
                hazards=tuple(merged_hazards),
                notes=tuple(merged_notes),
                tracktype=tracktype,
                maxspeed_kph=meta_src.get("maxspeed_kph"),
                branch_bearings=branches,
                landmarks=attached_landmarks,
            )
            surface = _surface_kind_for(highway, tracktype)
            prev_surface_kind = surface
            prev_highway = highway
        new_points.append(replace(p, osm=osm, surface_kind=surface))

    smoothed = _smooth_surface_hysteresis(new_points, config.surface_hysteresis_m)
    return replace(stage, points=tuple(smoothed), osm_available=True)
