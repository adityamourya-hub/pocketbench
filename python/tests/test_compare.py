import json

import pytest

from pocketbench import compare, session, simulate


def make(tmp_path, name, **kwargs):
    path = tmp_path / f"{name}.jsonl"
    simulate.write(path, **{"plan": "baseline", "seed": 1, **kwargs})
    return session.load(path)


def test_a_clear_difference_is_called_one(tmp_path):
    rows = compare.compare(
        make(tmp_path, "a", decode_tps=10), make(tmp_path, "b", decode_tps=15, seed=2)
    ).rows
    decode = next(r for r in rows if r.metric == "Decode speed, p256")
    assert decode.ratio == pytest.approx(1.5, rel=0.05)
    assert decode.verdict == "faster"


def test_overlapping_ranges_are_not_called_a_difference(tmp_path):
    rows = compare.compare(
        make(tmp_path, "a", decode_tps=10, noise=0.05),
        make(tmp_path, "b", decode_tps=10.1, seed=2, noise=0.05),
    ).rows
    assert next(r for r in rows if r.metric == "Decode speed, p256").verdict == "no clear difference"


def test_different_plans_are_refused(tmp_path):
    with pytest.raises(compare.NotComparable, match="plan"):
        compare.compare(make(tmp_path, "a"), make(tmp_path, "b", plan="sustained"))


def test_different_plan_versions_are_refused(tmp_path):
    a, b = make(tmp_path, "a"), make(tmp_path, "b")
    b.header["plan_version"] = 2
    with pytest.raises(compare.NotComparable, match="version"):
        compare.compare(a, b)


def test_what_else_changed_between_the_sessions_is_listed(tmp_path):
    a, b = make(tmp_path, "a"), make(tmp_path, "b")
    b.model["sha256"] = "00" * 32
    b.header["device"]["model"] = "Other phone"
    notes = compare.compare(a, b).notes
    assert any("model file" in n for n in notes)
    assert any("Other phone" in n for n in notes)


def test_same_name_with_a_different_hash_is_pointed_out(tmp_path):
    a, b = make(tmp_path, "a"), make(tmp_path, "b")
    b.model["sha256"] = "00" * 32
    assert any("same name" in n for n in compare.compare(a, b).notes)
    assert json.dumps(compare.compare(a, b).notes)
