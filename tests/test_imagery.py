import hashlib
import logging
from pathlib import Path

import pytest

from roadbooker.config import RoadbookConfig
from roadbooker.errors import ImageryError
from roadbooker.imagery import (
    EsriTileProvider,
    EsriVisionProvider,
    bounds_for_stage,
    cache_key,
    cached_image_path,
    enrich_stage_imagery,
)
from roadbooker.models import Stage, TrackPoint, TrackSurfaceKind


def _stage(n=3, lat0=45.0, lon0=10.0):
    pts = tuple(
        TrackPoint(
            lat=lat0 + i * 0.001,
            lon=lon0 + i * 0.001,
            ele=None,
            cum_km=float(i) * 0.5,
            seg_km=0.5 if i else 0.0,
            bearing_deg=45.0,
            heading_delta_deg=0.0,
            surface_kind=TrackSurfaceKind.TRACK,
        )
        for i in range(n)
    )
    return Stage(
        index=1,
        name="STAGE 1",
        selection=None,
        distance_km=float(n - 1) * 0.5,
        ss_km=float(n - 1) * 0.5,
        points=pts,
        waypoints=(),
        osm_available=False,
    )


class FakeTileProvider:
    def fetch(self, bounds):
        return b"\x89PNG\r\n\x1a\nsynthetic-image"


class FakeVisionProvider:
    def __init__(self, notes, confidence):
        self.notes = notes
        self.confidence = confidence

    def analyze(self, image_path, bounds):
        return self.notes, self.confidence


class FailingVisionProvider:
    def analyze(self, image_path, bounds):
        raise ImageryError("AI down")


def test_bounds_for_stage():
    stage = _stage(3)
    min_lat, min_lon, max_lat, max_lon = bounds_for_stage(stage)
    assert min_lat == 45.0
    assert min_lon == 10.0
    assert max_lat == 45.002
    assert max_lon == 10.002


def test_cache_key_is_stable_sha256():
    key1 = cache_key((45.0, 10.0, 45.002, 10.002), "esri")
    key2 = cache_key((45.0, 10.0, 45.002, 10.002), "esri")
    key3 = cache_key((45.0, 10.0, 45.002, 10.002), "opentopo")
    assert key1 == key2
    assert key1 != key3
    assert len(key1) == 64
    payload = "esri|45.000000,10.000000,45.002000,10.002000"
    assert key1 == hashlib.sha256(payload.encode("utf-8")).hexdigest()


def test_cached_image_path():
    path = cached_image_path("./cache/imagery", (45.0, 10.0, 45.002, 10.002), "esri")
    assert path.parent == Path("./cache/imagery")
    assert path.name.endswith(".png")


def test_enrich_writes_cache_and_attaches_imagery(tmp_path):
    stage = _stage()
    config = RoadbookConfig(enable_imagery=True, imagery_cache_dir=str(tmp_path))
    enriched = enrich_stage_imagery(stage, config, tile_provider=FakeTileProvider())
    assert enriched.imagery is not None
    assert enriched.imagery.source == config.imagery_source
    assert Path(enriched.imagery.image_path).exists()
    assert enriched.imagery.ai_notes == ()
    assert enriched.imagery.ai_confidence == 0.0


def test_cached_image_is_reused(tmp_path):
    stage = _stage()
    config = RoadbookConfig(enable_imagery=True, imagery_cache_dir=str(tmp_path))
    p = cached_image_path(config.imagery_cache_dir, bounds_for_stage(stage), "esri")
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_bytes(b"cached-bytes")

    class NoFetch:
        def fetch(self, bounds):
            raise AssertionError("should not be called when cache exists")

    enriched = enrich_stage_imagery(stage, config, tile_provider=NoFetch())
    assert enriched.imagery is not None
    assert enriched.imagery.image_path == str(p)
    assert Path(enriched.imagery.image_path).read_bytes() == b"cached-bytes"


def test_vision_provider_notes_are_validated(tmp_path):
    stage = _stage()
    config = RoadbookConfig(
        enable_imagery=True,
        imagery_cache_dir=str(tmp_path),
        ai_provider="auto",
    )
    enrich_stage_imagery(stage, config, tile_provider=FakeTileProvider())
    enriched = enrich_stage_imagery(
        stage,
        config,
        tile_provider=FakeTileProvider(),
        vision_provider=FakeVisionProvider(
            ["MOU / SOFT", "", "AD et 150m", 42], 0.75
        ),
    )
    assert enriched.imagery is not None
    assert enriched.imagery.ai_notes == ("MOU / SOFT", "AD et 150m")
    assert enriched.imagery.ai_confidence == pytest.approx(0.75)


def test_vision_failure_falls_back_to_no_notes(caplog, tmp_path):
    stage = _stage()
    config = RoadbookConfig(
        enable_imagery=True,
        imagery_cache_dir=str(tmp_path),
        ai_provider="auto",
    )
    with caplog.at_level(logging.WARNING):
        enriched = enrich_stage_imagery(
            stage,
            config,
            tile_provider=FakeTileProvider(),
            vision_provider=FailingVisionProvider(),
        )
    assert enriched.imagery is not None
    assert enriched.imagery.ai_notes == ()
    assert enriched.imagery.ai_confidence == 0.0
    assert "imagery=unavailable" in caplog.text


def test_tile_failure_returns_stag_without_imagery(caplog, tmp_path):
    stage = _stage()
    config = RoadbookConfig(enable_imagery=True, imagery_cache_dir=str(tmp_path))

    class DeadProvider:
        def fetch(self, bounds):
            raise ImageryError("nope")

    with caplog.at_level(logging.WARNING):
        enriched = enrich_stage_imagery(stage, config, tile_provider=DeadProvider())
    assert enriched.imagery is None
    assert "imagery=unavailable" in caplog.text


def test_placeholder_providers_raise_imagery_error():
    with pytest.raises(ImageryError):
        EsriTileProvider().fetch((45.0, 10.0, 45.1, 10.1))
    with pytest.raises(ImageryError):
        EsriVisionProvider().analyze("x.png", (45.0, 10.0, 45.1, 10.1))
