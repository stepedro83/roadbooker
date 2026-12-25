import json
import threading
import urllib.error
import urllib.request
from pathlib import Path

import pytest

from roadbooker.config import RoadbookConfig
from roadbooker.sim import create_server

REPO_ROOT = Path(__file__).resolve().parent.parent


@pytest.fixture
def sim_url():
    server = create_server(
        host="127.0.0.1",
        port=0,
        default_gpx=REPO_ROOT / "test" / "test1.gpx",
        config=RoadbookConfig(use_osm=False, auto_rally_zones=True),
    )
    thread = threading.Thread(target=server.serve_forever, daemon=True)
    thread.start()
    try:
        yield f"http://127.0.0.1:{server.server_port}"
    finally:
        server.shutdown()
        server.server_close()


def test_sim_serves_index_and_assets(sim_url):
    with urllib.request.urlopen(f"{sim_url}/") as resp:
        assert resp.status == 200
        html = resp.read().decode("utf-8")
        assert "ROADBOOKER" in html

    for asset in ("/styles.css", "/sim_engine.js", "/dashboard.js"):
        with urllib.request.urlopen(f"{sim_url}{asset}") as resp:
            assert resp.status == 200
            assert len(resp.read()) > 50


def test_sim_api_roadbook_returns_json(sim_url):
    with urllib.request.urlopen(f"{sim_url}/api/roadbook?use_osm=0&auto_zones=1") as resp:
        assert resp.status == 200
        data = json.loads(resp.read().decode("utf-8"))
        assert data["schema_version"] == "1.0"
        assert len(data["track"]) == 551
        assert len(data["available_stages"]) == 1
        assert len(data["speed_zones"]) == 1

    with pytest.raises(urllib.error.HTTPError) as exc_info:
        urllib.request.urlopen(f"{sim_url}/api/roadbook?use_osm=0&auto_zones=0&stage=5")
    assert exc_info.value.code == 400


def test_sim_api_generate_valid_and_invalid_gpx(sim_url):
    gpx_bytes = (REPO_ROOT / "test" / "test1.gpx").read_bytes()
    req = urllib.request.Request(
        f"{sim_url}/api/generate?use_osm=0&auto_zones=0",
        data=gpx_bytes,
        headers={"Content-Type": "application/gpx+xml"},
        method="POST",
    )
    with urllib.request.urlopen(req) as resp:
        assert resp.status == 200
        data = json.loads(resp.read().decode("utf-8"))
        assert data["speed_zones"] == []

    bad_req = urllib.request.Request(
        f"{sim_url}/api/generate",
        data=b"<broken",
        method="POST",
    )
    with pytest.raises(urllib.error.HTTPError) as exc_info:
        urllib.request.urlopen(bad_req)
    assert exc_info.value.code == 400
