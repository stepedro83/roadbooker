"""Command-line interface. Exit codes: 0 success, 1 usage, 2 bad input, 3 I/O/render."""

import argparse
import logging
import sys

from roadbooker import (
    __version__,
    export_digital_roadbook_to_dir,
    render_roadbook_to_dir,
)
from roadbooker.config import RoadbookConfig
from roadbooker.errors import InputError, RenderError

log = logging.getLogger(__name__)


class _Parser(argparse.ArgumentParser):
    def error(self, message: str) -> None:
        self.print_usage(sys.stderr)
        self.exit(1, f"{self.prog}: error: {message}\n")


def build_parser() -> argparse.ArgumentParser:
    parser = _Parser(
        prog="roadbooker",
        description="Generate FIM rally roadbooks from GPX + OSM data.",
    )
    parser.add_argument("--gpx", required=True, help="Path to GPX file.")
    parser.add_argument(
        "--out",
        default="./out",
        help="Output directory (default ./out). Writes page-1.svg, page-2.svg, ...",
    )
    osm_group = parser.add_mutually_exclusive_group()
    osm_group.add_argument(
        "--osm", dest="use_osm", action="store_true", help="Use OSM enrichment (default)."
    )
    osm_group.add_argument(
        "--no-osm", dest="use_osm", action="store_false", help="Disable OSM enrichment."
    )
    parser.set_defaults(use_osm=True)
    parser.add_argument(
        "--pages-per-stage",
        type=int,
        default=None,
        metavar="N",
        help="Cap rendered pages per stage at N (>= 1).",
    )
    parser.add_argument("--debug", action="store_true", help="Set logging level to DEBUG.")
    parser.add_argument(
        "--imagery", action="store_true",
        help="Enable route imagery (optional, non-FIM).",
    )
    parser.add_argument(
        "--imagery-source", default="esri",
        help="Tile source for imagery (default esri).",
    )
    parser.add_argument(
        "--imagery-cache-dir", default="./cache/imagery",
        help="Cache directory for imagery tiles (default ./cache/imagery).",
    )
    parser.add_argument(
        "--ai-provider", default="none",
        help="AI vision provider: none (default) or auto (OpenAI-compatible).",
    )
    parser.add_argument(
        "--format",
        dest="output_format",
        choices=("svg", "json"),
        default="svg",
        help="Output format: svg (A5 pages, default) or json (digital roadbook).",
    )
    parser.add_argument(
        "--osm-provider",
        choices=("overpass", "osmapi"),
        default="overpass",
        help="OSM backend provider (default overpass).",
    )
    parser.add_argument(
        "--auto-rally-zones",
        action="store_true",
        help="Synthesize FIM waypoints and a DZ/FZ speed zone when GPX has none.",
    )
    parser.add_argument(
        "--version", action="version", version=f"roadbooker {__version__}"
    )
    return parser


def main(argv: list[str] | None = None) -> int:
    parser = build_parser()
    args = parser.parse_args(argv)

    logging.basicConfig(level=logging.DEBUG if args.debug else logging.INFO)

    if args.pages_per_stage is not None and args.pages_per_stage < 1:
        parser.error("--pages-per-stage must be >= 1")

    config = RoadbookConfig(
        use_osm=args.use_osm,
        pages_per_stage=args.pages_per_stage,
        enable_imagery=args.imagery,
        imagery_source=args.imagery_source,
        imagery_cache_dir=args.imagery_cache_dir,
        ai_provider=args.ai_provider,
        osm_provider=args.osm_provider,
        auto_rally_zones=args.auto_rally_zones,
    )

    try:
        if args.output_format == "json":
            written = export_digital_roadbook_to_dir(args.gpx, args.out, config)
        else:
            written = render_roadbook_to_dir(args.gpx, args.out, config)
    except FileNotFoundError as exc:
        log.error("%s", exc)
        return 2
    except InputError as exc:
        log.error("%s", exc)
        return 2
    except RenderError as exc:
        log.error("%s", exc)
        return 3

    for path in written:
        log.info("Wrote %s", path)
    return 0


if __name__ == "__main__":
    sys.exit(main())
