import json

import pytest

from pocketbench import session, simulate, stats
from pocketbench.stats import Generation


def test_reproduces_every_shared_vector(repo):
    cases = json.loads((repo / "schema/vectors/two_point.json").read_text())["cases"]
    assert cases
    for case in cases:
        short, long = (
            Generation(g["wall_ns"], g["in"], g["cached"], g["out"]) for g in (case["short"], case["long"])
        )
        expect = case["expect"]
        if "rejected" in expect:
            with pytest.raises(stats.Rejected) as error:
                stats.two_point(short, long, case["tail_steps"])
            assert error.value.reason == expect["rejected"], case["name"]
            continue
        got = stats.two_point(short, long, case["tail_steps"])
        assert got.decode_tps == pytest.approx(expect["decode_tps"]), case["name"]
        assert got.prefill_ms == pytest.approx(expect["prefill_ms"]), case["name"]
        assert got.prefill_tps == pytest.approx(expect["prefill_tps"]), case["name"]


def test_reproduces_every_pair_vector(repo):
    cases = json.loads((repo / "schema/vectors/pair.json").read_text())["cases"]
    assert cases
    for case in cases:
        got = stats.evaluate_pair(case["short"], case["long"], case["tail_steps"])
        for field, want in case["expect"].items():
            assert getattr(got, field) == pytest.approx(want), f"{case['name']}: {field}"


def test_baseline_recovers_the_simulated_speed(tmp_path):
    path = tmp_path / "s.jsonl"
    simulate.write(path, plan="baseline", seed=3, decode_tps=12.5, noise=0.0)
    result = stats.analyse(session.load(path))
    assert [row.label for row in result.baseline] == ["p64", "p256", "p1024"]
    for row in result.baseline:
        assert row.pairs == 5
        assert row.decode.median == pytest.approx(12.5)


def test_the_two_timing_methods_agree(tmp_path):
    path = tmp_path / "s.jsonl"
    simulate.write(path, plan="baseline", seed=3, decode_tps=10, noise=0.0)
    for row in stats.analyse(session.load(path)).baseline:
        assert row.paired.median == pytest.approx(row.decode.median, rel=0.01)
        assert row.disagreement < 0.01


def test_a_miscounted_length_shows_up_as_disagreement(tmp_path):
    path = tmp_path / "s.jsonl"
    simulate.write(path, plan="baseline", seed=3, decode_tps=10, noise=0.0)
    loaded = session.load(path)
    for trial in loaded.trials:
        if trial["req_out"] > 1:
            trial["out"] = 100
    row = stats.analyse(loaded).baseline[0]
    assert row.decode.median == pytest.approx(10)
    assert row.disagreement > 0.2


def test_a_model_that_stops_early_still_gives_a_speed(baseline_file):
    loaded = session.load(baseline_file)
    next(t for t in loaded.trials if t["id"] == "p64-1-long").update(out=90, out_exact=False)
    row = stats.analyse(loaded).baseline[0]
    assert (row.pairs, len(row.paired.values)) == (5, 4)


def test_invalid_trials_never_reach_a_median(baseline_file):
    loaded = session.load(baseline_file)
    for trial in loaded.trials:
        if trial["id"] == "p64-1-long":
            trial.update(valid=False, reason="short_output", wall_ns=1)
    result = stats.analyse(loaded)
    assert result.baseline[0].pairs == 4
    assert result.excluded == {"short_output": 1}


def test_retention_reflects_throttling(tmp_path):
    path = tmp_path / "s.jsonl"
    simulate.write(path, plan="sustained", seed=1, decode_tps=10, throttle_to=0.6, noise=0.0)
    retention = stats.analyse(session.load(path)).retention
    assert 0.55 < retention < 0.75


def test_a_run_too_short_for_two_windows_has_no_retention(tmp_path):
    path = tmp_path / "s.jsonl"
    simulate.write(path, plan="sustained", seed=1, duration_s=200)
    assert stats.analyse(session.load(path)).retention is None


def test_peak_memory_is_the_largest_sample_and_keeps_its_split(baseline_file):
    loaded = session.load(baseline_file)
    loaded.samples.append({"t": "sample", "at_ns": 1, "rss_kb": 10**9, "rss_file_kb": 7, "rss_private_kb": 8})
    peak = stats.analyse(loaded).peak_memory
    assert (peak.resident_kb, peak.file_kb, peak.private_kb) == (10**9, 7, 8)
