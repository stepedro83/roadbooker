"""Local HTTP server for the roadbooker rolling FIM rally simulator."""

import argparse
import json
import logging
import sys
import urllib.parse
import webbrowser
from dataclasses import replace
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

from roadbooker import generate_digital_roadbook, generate_digital_roadbook_from_string
from roadbooker.config import RoadbookConfig
from roadbooker.errors import InputError

log = logging.getLogger(__name__)

_WEB_DIR = Path(__file__).resolve().parent / "web"
_MAX_UPLOAD_BYTES = 10 * 1024 * 1024  # 10 MB

_STATIC_FILES: dict[str, tuple[str, str]] = {
    "/": ("index.html", "text/html; charset=utf-8"),
    "/index.html": ("index.html", "text/html; charset=utf-8"),
    "/styles.css": ("styles.css", "text/css; charset=utf-8"),
    "/sim_engine.js": ("sim_engine.js", "application/javascript; charset=utf-8"),
    "/dashboard.js": ("dashboard.js", "application/javascript; charset=utf-8"),
}


def _parse_bool_param(params: dict[str, list[str]], key: str, default: bool) -> bool:
    raw = params.get(key)
    if not raw:
        return default
    val = raw[0].strip().lower()
    if val in ("1", "true", "yes", "on"):
        return True
    if val in ("0", "false", "no", "off"):
        return False
    return default


def _parse_stage_param(params: dict[str, list[str]], default: int = 1) -> int:
    raw = params.get("stage")
    if not raw:
        return default
    try:
        return max(1, int(raw[0]))
    except ValueError:
        return default


class _SimServer(ThreadingHTTPServer):
    allow_reuse_address = True

    def __init__(
        self,
        server_address: tuple[str, int],
        handler_class: type[BaseHTTPRequestHandler],
        default_gpx: Path | None,
        base_config: RoadbookConfig,
    ) -> None:
        super().__init__(server_address, handler_class)
        self.default_gpx = default_gpx
        self.base_config = base_config


class _SimHandler(BaseHTTPRequestHandler):
    server: _SimServer  # type: ignore[assignment]

    def log_message(self, format: str, *args) -> None:  # noqa: A002
        log.debug("%s - %s", self.address_string(), format % args)

    def _send_bytes(self, status: int, content_type: str, body: bytes) -> None:
        self.send_response(status)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(body)

    def _send_json(self, status: int, payload: dict) -> None:
        raw = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        self._send_bytes(status, "application/json; charset=utf-8", raw)

    def _config_from_query(self, params: dict[str, list[str]]) -> RoadbookConfig:
        base = self.server.base_config
        return replace(
            base,
            use_osm=_parse_bool_param(params, "use_osm", base.use_osm),
            auto_rally_zones=_parse_bool_param(params, "auto_zones", base.auto_rally_zones),
        )

    def do_GET(self) -> None:  # noqa: N802
        parsed = urllib.parse.urlparse(self.path)
        path = parsed.path
        params = urllib.parse.parse_qs(parsed.query)

        if path in _STATIC_FILES:
            filename, mime = _STATIC_FILES[path]
            target = _WEB_DIR / filename
            if not target.exists():
                self._send_json(404, {"error": f"Missing asset: {filename}"})
                return
            self._send_bytes(200, mime, target.read_bytes())
            return

        if path == "/api/roadbook":
            if self.server.default_gpx is None or not self.server.default_gpx.exists():
                self._send_json(404, {"error": "No default GPX configured on server"})
                return
            try:
                cfg = self._config_from_query(params)
                stage_idx = _parse_stage_param(params, 1)
                bundle = generate_digital_roadbook(
                    self.server.default_gpx, cfg, stage_index=stage_idx
                )
                self._send_json(200, bundle)
            except (InputError, FileNotFoundError) as exc:
                self._send_json(400, {"error": str(exc)})
            except Exception as exc:
                log.exception("Failed generating roadbook")
                self._send_json(500, {"error": str(exc)})
            return

        self._send_json(404, {"error": f"Not found: {path}"})

    def do_POST(self) -> None:  # noqa: N802
        parsed = urllib.parse.urlparse(self.path)
        if parsed.path != "/api/generate":
            self._send_json(404, {"error": f"Not found: {parsed.path}"})
            return

        params = urllib.parse.parse_qs(parsed.query)
        try:
            content_len = int(self.headers.get("Content-Length", "0"))
        except ValueError:
            self._send_json(400, {"error": "Invalid Content-Length header"})
            return

        if content_len <= 0:
            self._send_json(400, {"error": "Empty GPX upload body"})
            return
        if content_len > _MAX_UPLOAD_BYTES:
            self._send_json(413, {"error": "GPX upload exceeds 10 MB limit"})
            return

        raw = self.rfile.read(content_len)
        try:
            xml_text = raw.decode("utf-8")
        except UnicodeDecodeError as exc:
            self._send_json(400, {"error": f"GPX must be UTF-8 encoded: {exc}"})
            return

        try:
            cfg = self._config_from_query(params)
            stage_idx = _parse_stage_param(params, 1)
            bundle = generate_digital_roadbook_from_string(
                xml_text, source_name="<upload>", config=cfg, stage_index=stage_idx
            )
            self._send_json(200, bundle)
        except InputError as exc:
            self._send_json(400, {"error": str(exc)})
        except Exception as exc:
            log.exception("Failed generating uploaded roadbook")
            self._send_json(500, {"error": str(exc)})


def create_server(
    host: str = "127.0.0.1",
    port: int = 8765,
    default_gpx: str | Path | None = None,
    config: RoadbookConfig | None = None,
) -> _SimServer:
    """Create a configured simulator HTTP server without starting the loop."""
    gpx_path = Path(default_gpx) if default_gpx is not None else None
    cfg = config or RoadbookConfig(use_osm=True, auto_rally_zones=False)
    return _SimServer((host, port), _SimHandler, gpx_path, cfg)


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        prog="roadbooker-sim",
        description="Run the roadbooker rolling FIM rally web simulator.",
    )
    default_sample = Path("test/test1.gpx")
    parser.add_argument(
        "--gpx",
        default=str(default_sample) if default_sample.exists() else None,
        help="Default GPX track to load at startup (default test/test1.gpx if present).",
    )
    parser.add_argument("--host", default="127.0.0.1", help="Bind address (default 127.0.0.1).")
    parser.add_argument("--port", type=int, default=8765, help="Port (default 8765).")
    osm_group = parser.add_mutually_exclusive_group()
    osm_group.add_argument(
        "--osm",
        dest="use_osm",
        action="store_true",
        help="Enable real OSM Overpass enrichment (default).",
    )
    osm_group.add_argument(
        "--no-osm",
        dest="use_osm",
        action="store_false",
        help="Disable OSM enrichment.",
    )
    parser.set_defaults(use_osm=True)
    zones_group = parser.add_mutually_exclusive_group()
    zones_group.add_argument(
        "--auto-rally-zones",
        dest="auto_rally_zones",
        action="store_true",
        help="Synthesize FIM waypoints and DZ/FZ zones when GPX has none.",
    )
    zones_group.add_argument(
        "--no-auto-rally-zones",
        dest="auto_rally_zones",
        action="store_false",
        help="Use only real GPX/OSM features with no synthetic data (default).",
    )
    parser.set_defaults(auto_rally_zones=False)
    parser.add_argument(
        "--no-browser", action="store_true", help="Do not automatically open a web browser."
    )
    parser.add_argument("--debug", action="store_true", help="Enable DEBUG logging.")
    return parser


def main(argv: list[str] | None = None) -> int:
    parser = build_parser()
    args = parser.parse_args(argv)
    logging.basicConfig(level=logging.DEBUG if args.debug else logging.INFO)

    cfg = RoadbookConfig(
        use_osm=args.use_osm,
        auto_rally_zones=args.auto_rally_zones,
    )
    server = create_server(args.host, args.port, args.gpx, cfg)
    url = f"http://{args.host}:{server.server_port}/"
    log.info("Roadbooker FIM Simulator listening at %s", url)
    if args.gpx:
        log.info("Default GPX: %s", args.gpx)
    if not args.no_browser:
        webbrowser.open(url)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        log.info("Shutting down simulator server.")
    finally:
        server.server_close()
    return 0


if __name__ == "__main__":
    sys.exit(main())
