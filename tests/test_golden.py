from pathlib import Path

from roadbooker import generate_roadbook
from roadbooker.config import RoadbookConfig
from roadbooker.render import render_page

REPO_ROOT = Path(__file__).resolve().parent.parent


def test_golden_page_1_svg_matches():
    config = RoadbookConfig(use_osm=False, pages_per_stage=1)
    pages = generate_roadbook(REPO_ROOT / "test" / "test1.gpx", config)
    svg = render_page(pages[0], config)
    golden = (REPO_ROOT / "test" / "golden" / "page-1.svg").read_text()
    assert svg == golden
