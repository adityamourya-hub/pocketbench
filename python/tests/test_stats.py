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


def test_baseline_recovers_the_simulated_speed(tmp_path):
    path = tmp_path / "s.jsonl"
    simulate.write(path, plan="baseline", seed=3, decode_tps=12.5, noise=0.0)
    result = stats.analyse(session.load(path))
    assert [row.label for row in result.baseline] == ["p64", "p256", "p1024"]
    for row in result.baseline:
        assert row.pairs == 5
        assert row.decode.median == pytest.approx(12.5)


def test_the_two_timing_methods_agree_when_token_counts_are_right(tmp_path):
    path = tmp_path / "s.jsonl"
    simulate.write(path, plan="baseline", seed=3, decode_tps=10, noise=0.0)
    row = stats.analyse(session.load(path)).baseline[0]
    assert row.sdk_decode.median == pytest.approx(row.decode.median, rel=0.01)
    assert row.disagreement < 0.01


def test_using_the_engines_own_count_would_skew_the_result(tmp_path):
    path = tmp_path / "s.jsonl"
    simulate.write(path, plan="baseline", seed=3, decode_tps=10, noise=0.0)
    loaded = session.load(path)
    for trial in loaded.trials:
        assert trial["out_reported"] <= trial["out"]
        trial["out"] = trial["out_reported"]
    row = stats.analyse(loaded).baseline[0]
    assert row.decode.median < 9.95
    assert row.disagreement > 0.005


def test_invalid_trials_never_reach_a_median(baseline_file):
    loaded = session.load(baseline_file)
    for trial in loaded.trials:
        if trial["id"] == "p64-1-long":
            trial.update(valid=False, reason="short_output", wall_ns=1)
    result = stats.analyse(loaded)
    assert result.baseline[0].pairs == 4
    assert result.excluded == {"short_output": 1}


def test_a_pair_whose_halves_do_not_match_is_counted_as_excluded(baseline_file):
    loaded = session.load(baseline_file)
    next(t for t in loaded.trials if t["id"] == "p64-1-long")["in"] += 50
    result = stats.analyse(loaded)
    assert result.baseline[0].pairs == 4
    assert result.excluded == {"prefill_mismatch": 1}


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
