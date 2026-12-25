import subprocess
import sys
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parent.parent


def _run(*args):
    return subprocess.run(
        [sys.executable, str(REPO_ROOT / "roadbooker.py"), *args],
        capture_output=True,
        text=True,
        cwd=REPO_ROOT,
    )


def test_help_exits_zero():
    result = _run("--help")
    assert result.returncode == 0
    assert "--gpx" in result.stdout


def test_version_prints_and_exits_zero():
    result = _run("--version")
    assert result.returncode == 0
    assert result.stdout.strip().startswith("roadbooker 0.")


def test_missing_gpx_file_exits_two(tmp_path):
    out = tmp_path / "out"
    result = _run("--gpx", str(tmp_path / "nope.gpx"), "--out", str(out), "--no-osm")
    assert result.returncode == 2


def test_missing_gpx_flag_exits_one():
    result = _run()
    assert result.returncode == 1


def test_invalid_gpx_exits_two(tmp_path):
    bad = tmp_path / "bad.gpx"
    bad.write_text("<not-gpx></not-gpx>")
    out = tmp_path / "out"
    result = _run("--gpx", str(bad), "--out", str(out), "--no-osm")
    assert result.returncode == 2


def test_no_osm_renders_page_one(tmp_path):
    out = tmp_path / "out"
    result = _run(
        "--gpx", str(REPO_ROOT / "test" / "test1.gpx"),
        "--out", str(out), "--no-osm", "--pages-per-stage", "1",
    )
    assert result.returncode == 0
    page = out / "page-1.svg"
    assert page.exists()
    text = page.read_text()
    assert text.startswith("<svg") and text.strip().endswith("</svg>")


def test_pages_per_stage_must_be_at_least_one(tmp_path):
    result = _run(
        "--gpx", str(REPO_ROOT / "test" / "test1.gpx"),
        "--out", str(tmp_path),
        "--pages-per-stage", "0",
    )
    assert result.returncode == 1
