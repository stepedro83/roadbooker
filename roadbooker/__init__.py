"""roadbooker — FIM rally roadbooks from GPX + OSM data."""

import logging
from dataclasses import replace
from pathlib import Path
from typing import Union

from roadbooker.analysis import classify_stage, synthesize_rally_events
from roadbooker.config import RoadbookConfig
from roadbooker.digital import build_digital_roadbook, digital_roadbook_to_json
from roadbooker.errors import InputError, RenderError
from roadbooker.geometry import normalize_tracks
from roadbooker.gpx import parse_gpx, parse_gpx_string
from roadbooker.imagery import enrich_stage_imagery
from roadbooker.layout import paginate_stage
from roadbooker.models import RoadbookPage
from roadbooker.osm import OsmapiProvider, OsmProvider, OverpassProvider, enrich_stage
from roadbooker.render import render_page

__version__ = "0.1.0"

log = logging.getLogger(__name__)

PathLike = Union[str, Path]


def _default_osm_provider(config: RoadbookConfig) -> OsmProvider:
    if config.osm_provider == "osmapi":
        return OsmapiProvider()
    return OverpassProvider(
        cache_dir=config.osm_cache_dir,
        url=config.overpass_url,
        timeout_s=config.overpass_timeout_s,
    )


def _prepare_stage_elements(
    stage, config: RoadbookConfig, osm_provider: OsmProvider | None
):
    """Run OSM enrichment → simplify → analysis (+ optional rally zone synthesis)."""
    if config.use_osm:
        provider = osm_provider if osm_provider is not None else _default_osm_provider(config)
        stage = enrich_stage(stage, provider, config)
    if config.enable_imagery:
        stage = enrich_stage_imagery(stage, config)
    elements = classify_stage(stage, config)
    if config.auto_rally_zones:
        elements = synthesize_rally_events(stage, elements, config)
    return stage, elements


def _process_stage(
    stage, config: RoadbookConfig, osm_provider: OsmProvider | None
):
    """Run OSM enrichment → simplify → analysis → pagination for one stage."""
    stage, elements = _prepare_stage_elements(stage, config, osm_provider)
    pages = paginate_stage(stage, elements, config)
    return stage, pages


def generate_roadbook(
    gpx_path: PathLike,
    config: RoadbookConfig | None = None,
    osm_provider: OsmProvider | None = None,
) -> list[RoadbookPage]:
    """Parse, analyze, and paginate a GPX file into roadbook pages."""
    config = config or RoadbookConfig()
    gpx_data = parse_gpx(gpx_path)
    stages = normalize_tracks(gpx_data)
    if not stages:
        raise InputError("No tracks found in GPX")

    all_pages: list[RoadbookPage] = []
    for stage in stages:
        _, pages = _process_stage(stage, config, osm_provider)
        for page in pages:
            # Global page numbering across stages
            all_pages.append(replace(page, page_number=len(all_pages) + 1))

    total = len(all_pages)
    all_pages = [replace(p, total_pages=total) for p in all_pages]
    return all_pages


def _build_digital_from_stages(
    stages: list,
    stage_index: int,
    config: RoadbookConfig,
    osm_provider: OsmProvider | None,
) -> dict:
    if not stages:
        raise InputError("No tracks found in GPX")
    if stage_index < 1 or stage_index > len(stages):
        raise InputError(f"Stage {stage_index} out of range (1..{len(stages)})")
    stage, elements = _prepare_stage_elements(stages[stage_index - 1], config, osm_provider)
    bundle = build_digital_roadbook(stage, elements, config)
    bundle["available_stages"] = [
        {
            "index": s.index,
            "name": s.name,
            "distance_km": round(s.distance_km, 2),
            "points": len(s.points),
        }
        for s in stages
    ]
    return bundle


def generate_digital_roadbook_from_string(
    xml_text: str,
    source_name: str = "<upload>",
    config: RoadbookConfig | None = None,
    osm_provider: OsmProvider | None = None,
    stage_index: int = 1,
) -> dict:
    """Parse GPX XML text and return a digital roadbook dictionary."""
    config = config or RoadbookConfig()
    gpx_data = parse_gpx_string(xml_text, source_name)
    stages = normalize_tracks(gpx_data)
    return _build_digital_from_stages(stages, stage_index, config, osm_provider)


def generate_digital_roadbook(
    gpx_path: PathLike,
    config: RoadbookConfig | None = None,
    osm_provider: OsmProvider | None = None,
    stage_index: int = 1,
) -> dict:
    """Parse a GPX file and return a digital roadbook dictionary."""
    config = config or RoadbookConfig()
    gpx_data = parse_gpx(gpx_path)
    stages = normalize_tracks(gpx_data)
    return _build_digital_from_stages(stages, stage_index, config, osm_provider)


def render_roadbook_to_dir(
    gpx_path: PathLike,
    out_dir: PathLike,
    config: RoadbookConfig | None = None,
    osm_provider: OsmProvider | None = None,
) -> list[Path]:
    """Render the roadbook to SVG files in `out_dir`. Never writes a partial set."""
    config = config or RoadbookConfig()
    pages = generate_roadbook(gpx_path, config, osm_provider)

    # Render all pages in memory first, validate, then write.
    svgs: list[tuple[int, str]] = []
    for page in pages:
        svg = render_page(page, config)
        if not svg.strip() or not svg.startswith("<svg"):
            raise RenderError("SVG render produced invalid output")
        svgs.append((page.page_number, svg))

    out = Path(out_dir)
    try:
        out.mkdir(parents=True, exist_ok=True)
        written: list[Path] = []
        for page_number, svg in svgs:
            path = out / f"page-{page_number}.svg"
            path.write_text(svg, encoding="utf-8")
            written.append(path)
    except OSError as exc:
        raise RenderError(f"Failed to write output: {exc}") from exc
    return written


def export_digital_roadbook_to_dir(
    gpx_path: PathLike,
    out_dir: PathLike,
    config: RoadbookConfig | None = None,
    osm_provider: OsmProvider | None = None,
) -> list[Path]:
    """Export a digital roadbook JSON bundle to `out_dir/roadbook.json`."""
    config = config or RoadbookConfig()
    bundle = generate_digital_roadbook(gpx_path, config, osm_provider)
    payload = digital_roadbook_to_json(bundle)
    out = Path(out_dir)
    try:
        out.mkdir(parents=True, exist_ok=True)
        path = out / "roadbook.json"
        path.write_text(payload, encoding="utf-8")
    except OSError as exc:
        raise RenderError(f"Failed to write output: {exc}") from exc
    return [path]
