import re
import xml.etree.ElementTree as ET

import pytest

from pocketbench import report, session, simulate


def render(path):
    return report.render(session.load(path))


def test_the_headline_numbers_are_in_the_page(tmp_path):
    path = tmp_path / "s.jsonl"
    simulate.write(path, plan="baseline", seed=1, decode_tps=12.5, noise=0.0)
    assert "12.5" in render(path)


def test_a_simulated_session_can_never_pass_for_a_measurement(baseline_file):
    html = render(baseline_file)
    assert "Simulated data" in html
    assert "not a measurement" in html


def test_a_real_device_gets_no_such_banner(baseline_file):
    loaded = session.load(baseline_file)
    loaded.header["device"]["soc"] = "Tensor G5"
    assert "Simulated data" not in report.render(loaded)


def test_excluded_trials_are_listed_with_reasons(baseline_file):
    loaded = session.load(baseline_file)
    loaded.trials[1].update(valid=False, reason="left_foreground")
    html = report.render(loaded)
    assert "left_foreground" in html or "The app left the foreground" in html


def test_overridden_conditions_are_shown(baseline_file):
    loaded = session.load(baseline_file)
    loaded.header["conditions"] = [{"name": "unplugged", "ok": False, "value": "charging over USB"}]
    assert "charging over USB" in report.render(loaded)


def test_two_methods_that_disagree_raise_a_flag(baseline_file):
    loaded = session.load(baseline_file)
    assert "two timing methods" not in report.render(loaded)
    for trial in loaded.trials:
        trial["sdk_tps"] = trial["sdk_tps"] * 1.3
    assert "two timing methods" in report.render(loaded)


def test_text_from_the_file_is_escaped(baseline_file):
    loaded = session.load(baseline_file)
    loaded.model["name"] = "<script>alert(1)</script>"
    html = report.render(loaded)
    assert "<script>alert(1)" not in html
    assert "&lt;script&gt;" in html


@pytest.mark.parametrize("fixture", ["baseline_file", "sustained_file"])
def test_every_chart_is_well_formed_and_named_for_screen_readers(request, fixture):
    html = render(request.getfixturevalue(fixture))
    charts = re.findall(r"<svg.*?</svg>", html, re.S)
    assert charts
    for chart in charts:
        root = ET.fromstring(chart)
        assert root.get("role") == "img"
        assert root.get("aria-label")
    assert "nan" not in html.lower().replace("nanosecond", "")


def test_the_page_loads_nothing_from_the_network(sustained_file):
    html = render(sustained_file)
    assert not re.search(r"""(src|href)=["']https?://(?!github\.com)""", html)
    assert "@import" not in html


def test_a_session_with_no_valid_trials_still_renders(baseline_file):
    loaded = session.load(baseline_file)
    for trial in loaded.trials:
        trial.update(valid=False, reason="short_output")
    assert "No valid" in report.render(loaded)
