"""Shared fixtures & mock providers for roadbooker tests."""

from pathlib import Path

import pytest

REPO_ROOT = Path(__file__).resolve().parent.parent
TEST_GPX = REPO_ROOT / "test" / "test1.gpx"


@pytest.fixture
def gpx_path() -> Path:
    return TEST_GPX
