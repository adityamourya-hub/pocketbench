"""Comparing two sessions, and refusing to when the comparison would mean nothing."""

from __future__ import annotations

from dataclasses import dataclass

from pocketbench.session import Session
from pocketbench.stats import Spread, analyse


class NotComparable(Exception):
    pass


@dataclass(frozen=True)
class Row:
    metric: str
    unit: str
    a: float
    b: float
    verdict: str

    @property
    def ratio(self) -> float:
        return self.b / self.a


@dataclass(frozen=True)
class Comparison:
    rows: list[Row]
    notes: list[str]


def compare(a: Session, b: Session) -> Comparison:
    if a.header["plan_id"] != b.header["plan_id"]:
        raise NotComparable(f"different plans: {a.header['plan_id']} and {b.header['plan_id']}")
    if a.header["plan_version"] != b.header["plan_version"]:
        raise NotComparable(
            f"different plan versions: {a.header['plan_version']} and {b.header['plan_version']}"
        )
    left, right = analyse(a), analyse(b)
    rows: list[Row] = []
    others = {row.label: row for row in right.baseline}
    for row in left.baseline:
        other = others.get(row.label)
        if other is None:
            continue
        rows.append(_speed(f"Decode speed, {row.label}", row.decode, other.decode))
        if row.prefill and other.prefill:
            rows.append(_speed(f"Prefill speed, {row.label}", row.prefill, other.prefill))
    if left.retention and right.retention:
        rows.append(
            Row("Sustained retention", "%", left.retention * 100, right.retention * 100, "one run each")
        )
    if left.peak_memory and right.peak_memory:
        mib = (m.resident_kb / 1024 for m in (left.peak_memory, right.peak_memory))
        rows.append(Row("Peak memory", "MiB", *mib, "one run each"))
    return Comparison(rows, _differences(a, b))


def _speed(metric: str, a: Spread, b: Spread) -> Row:
    """With a handful of repeats, separate ranges are the honest bar. A p-value would overstate it."""
    verdict = "no clear difference" if a.overlaps(b) else "faster" if b.median > a.median else "slower"
    return Row(metric, "tokens/s", a.median, b.median, verdict)


def _differences(a: Session, b: Session) -> list[str]:
    notes = []
    for label, get in (
        ("phone", lambda s: f"{s.header['device'].get('manufacturer')} {s.header['device'].get('model')}"),
        ("Android version", lambda s: s.header["device"].get("android_sdk")),
        ("app version", lambda s: s.header.get("app_version")),
        ("SDK version", lambda s: s.header.get("sdk_version")),
        ("backend", lambda s: (s.model or {}).get("backend")),
        ("context length", lambda s: (s.model or {}).get("context_length")),
    ):
        if get(a) != get(b):
            notes.append(f"Different {label}: {get(a)} and {get(b)}")
    if a.model and b.model and a.model["sha256"] != b.model["sha256"]:
        if a.model["file"] == b.model["file"]:
            notes.append(f"Different model file, despite the same name: {a.model['file']}")
        else:
            notes.append(f"Different model file: {a.model['file']} and {b.model['file']}")
    for session in (a, b):
        failed = [c["name"] for c in session.header.get("conditions", []) if not c["ok"]]
        if failed:
            notes.append(f"{session.name} ran with checks overridden: {', '.join(failed)}")
        if session.status != "completed":
            notes.append(f"{session.name} did not complete: {session.status}")
    return notes
