from pathlib import Path

import pytest

from pocketbench import simulate

REPO = Path(__file__).resolve().parents[2]


@pytest.fixture
def repo():
    return REPO


@pytest.fixture
def baseline_file(tmp_path):
    path = tmp_path / "baseline.jsonl"
    simulate.write(path, plan="baseline", seed=1)
    return path


@pytest.fixture
def sustained_file(tmp_path):
    path = tmp_path / "sustained.jsonl"
    simulate.write(path, plan="sustained", seed=1)
    return path
