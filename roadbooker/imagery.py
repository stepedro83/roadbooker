"""Route imagery (optional, non-FIM). Layer 2: tile fetch + vision analysis + cache."""

import hashlib
import logging
from dataclasses import replace
from pathlib import Path
from typing import Protocol

from roadbooker.config import RoadbookConfig
from roadbooker.errors import ImageryError
from roadbooker.models import Stage, StageImagery

log = logging.getLogger(__name__)


class TileProvider(Protocol):
    """Fetches an image for a bounding box. Returns PNG/JPEG bytes."""

    def fetch(self, bounds: tuple[float, float, float, float]) -> bytes:
        ...


class VisionProvider(Protocol):
    """Analyzes an image and returns hazard/surface notes + confidence."""

    def analyze(
        self, image_path: str, bounds: tuple[float, float, float, float]
    ) -> tuple[list[str], float]:
        ...


class EsriTileProvider:
    """Placeholder for Esri World Imagery XYZ tiles (HTTP, no key).

    Raises ImageryError — network access is opt-in and tests never hit the network.
    """

    def fetch(self, bounds: tuple[float, float, float, float]) -> bytes:
        raise ImageryError("Esri tile fetch is not implemented yet")


class EsriVisionProvider:
    """Placeholder AI vision adapter (OpenAI-compatible). Raises ImageryError."""

    def analyze(
        self, image_path: str, bounds: tuple[float, float, float, float]
    ) -> tuple[list[str], float]:
        raise ImageryError("AI vision provider is not implemented yet")


def bounds_for_stage(stage: Stage) -> tuple[float, float, float, float]:
    """(min_lat, min_lon, max_lat, max_lon) of the track."""
    lats = [p.lat for p in stage.points]
    lons = [p.lon for p in stage.points]
    return min(lats), min(lons), max(lats), max(lons)


def cache_key(bounds: tuple[float, float, float, float], source: str) -> str:
    min_lat, min_lon, max_lat, max_lon = bounds
    payload = f"{source}|{min_lat:.6f},{min_lon:.6f},{max_lat:.6f},{max_lon:.6f}"
    return hashlib.sha256(payload.encode("utf-8")).hexdigest()


def cached_image_path(cache_dir: str | Path, bounds, source) -> Path:
    key = cache_key(bounds, source)
    return Path(cache_dir) / f"{key}.png"


def stage_imagery_bounds(stage: Stage) -> tuple[float, float, float, float]:
    return bounds_for_stage(stage)


def enrich_stage_imagery(
    stage: Stage,
    config: RoadbookConfig,
    tile_provider: TileProvider | None = None,
    vision_provider: VisionProvider | None = None,
) -> Stage:
    """Attach cached imagery (+ valid notes) to the stage. Never crashes."""
    try:
        bounds = bounds_for_stage(stage)
        source = config.imagery_source
        image_path = cached_image_path(config.imagery_cache_dir, bounds, source)

        if not image_path.exists():
            provider = tile_provider if tile_provider is not None else EsriTileProvider()
            data = provider.fetch(bounds)
            if not isinstance(data, bytes) or not data:
                raise ImageryError("Tile provider returned invalid image payload")
            image_path.parent.mkdir(parents=True, exist_ok=True)
            image_path.write_bytes(data)

        ai_notes: list[str] = []
        ai_confidence = 0.0
        if config.ai_provider != "none":
            v_provider = vision_provider if vision_provider is not None else EsriVisionProvider()
            try:
                notes, confidence = v_provider.analyze(str(image_path), bounds)
                ai_notes = [n for n in notes if isinstance(n, str) and n.strip()]
                ai_confidence = float(confidence)
            except (ImageryError, Exception) as exc:
                log.warning("imagery=unavailable: vision failed: %s", exc)

        imagery = StageImagery(
            bounds=bounds,
            image_path=str(image_path),
            ai_notes=tuple(ai_notes),
            ai_confidence=ai_confidence,
            source=source,
        )
        return replace(stage, imagery=imagery)
    except ImageryError as exc:
        log.warning("imagery=unavailable: %s", exc)
        return replace(stage, imagery=None)
    except Exception as exc:  # defensive: never crash the pipeline
        log.warning("imagery=unavailable: %s", exc)
        return replace(stage, imagery=None)
