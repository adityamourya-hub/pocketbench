"""Every published number is computed here, from the raw times in a session file.

``PairResult.kt`` and ``TwoPoint.kt`` in the app implement the same rules. Both languages are held to the
vectors in ``schema/vectors``.
"""

from __future__ import annotations

from collections import Counter
from contextlib import suppress
from dataclasses import dataclass
from statistics import median

from pocketbench.session import Session

WINDOW_NS = 120 * 10**9
MIN_PREFILL_TOLERANCE = 2
PREFILL_TOLERANCE = 0.02


class Rejected(Exception):
    def __init__(self, reason: str):
        super().__init__(reason)
        self.reason = reason


@dataclass(frozen=True)
class Generation:
    wall_ns: int
    input_tokens: int
    cached_tokens: int | None
    output_tokens: int

    @property
    def prefill_tokens(self) -> int:
        return self.input_tokens - (self.cached_tokens or 0)


@dataclass(frozen=True)
class Estimate:
    decode_tps: float
    prefill_ms: float | None
    prefill_tps: float | None


def two_point(short: Generation, long: Generation, tail_steps: int) -> Estimate:
    """Decode and prefill speed from the difference of two generations. The cross-check, not the result.

    A generation of n tokens costs ``prefill + (n + tail_steps) * step``, where the tail is any decoding
    the engine does after the last token. Subtracting two cancels the prefill, but only as far as it took
    equally long both times. On long prompts, ordinary variation there is large next to the decode time.
    """
    extra_tokens = long.output_tokens - short.output_tokens
    if extra_tokens < 1:
        raise Rejected("same_length")
    allowed = max(MIN_PREFILL_TOLERANCE, int(short.prefill_tokens * PREFILL_TOLERANCE))
    if abs(long.prefill_tokens - short.prefill_tokens) > allowed:
        raise Rejected("prefill_mismatch")
    extra_ns = long.wall_ns - short.wall_ns
    if extra_ns <= 0:
        raise Rejected("non_positive_difference")
    step_ns = extra_ns / extra_tokens
    prefill_ms = (short.wall_ns - (short.output_tokens + tail_steps) * step_ns) / 1e6
    if prefill_ms <= 0:
        return Estimate(1e9 / step_ns, None, None)
    prefill_tps = short.prefill_tokens / (prefill_ms / 1e3) if short.prefill_tokens > 0 else None
    return Estimate(1e9 / step_ns, prefill_ms, prefill_tps)


@dataclass(frozen=True)
class PairResult:
    decode_tps: float
    prefill_ms: float | None
    prefill_tps: float | None
    paired_tps: float | None


def evaluate_pair(short: dict, long: dict, tail_steps: int) -> PairResult:
    """Decode speed is the engine's rate over the long half, which spans only decoding.

    Prefill is what remains of the short half once its own decoding is taken off. ``paired_tps`` gets the
    decode speed a second way, purely to check the first. It needs exact token counts.
    """
    rate = long["sdk_tps"]
    first = generation(short)
    prefill_ms = first.wall_ns / 1e6 - (first.output_tokens + tail_steps) * 1e3 / rate
    paired = None
    if short["out_exact"] and long["out_exact"]:
        with suppress(Rejected):
            paired = two_point(first, generation(long), tail_steps).decode_tps
    if prefill_ms <= 0:
        return PairResult(rate, None, None, paired)
    prefill_tps = first.prefill_tokens / (prefill_ms / 1e3) if first.prefill_tokens > 0 else None
    return PairResult(rate, prefill_ms, prefill_tps, paired)


@dataclass(frozen=True)
class Spread:
    values: tuple[float, ...]

    @property
    def median(self) -> float:
        return median(self.values)

    @property
    def low(self) -> float:
        return min(self.values)

    @property
    def high(self) -> float:
        return max(self.values)

    def overlaps(self, other: Spread) -> bool:
        return self.low <= other.high and other.low <= self.high


def spread(values) -> Spread | None:
    kept = tuple(v for v in values if v is not None)
    return Spread(kept) if kept else None


@dataclass(frozen=True)
class BaselineRow:
    label: str
    prompt_tokens: int
    pairs: int
    decode: Spread
    prefill: Spread | None
    first_text_ms: Spread | None
    paired: Spread | None

    @property
    def disagreement(self) -> float:
        """How far apart the two independent ways of measuring decode speed are, as a share."""
        return abs(self.paired.median / self.decode.median - 1) if self.paired else 0.0


@dataclass(frozen=True)
class Memory:
    resident_kb: int
    file_kb: int | None
    private_kb: int | None


@dataclass(frozen=True)
class Point:
    seconds: float
    value: float


@dataclass(frozen=True)
class Analysis:
    baseline: list[BaselineRow]
    sustained: list[Point]
    headroom: list[Point]
    retention: float | None
    peak_memory: Memory | None
    load_ms: float | None
    excluded: dict[str, int]
    missed_cooldowns: int


def generation(trial: dict) -> Generation:
    return Generation(trial["wall_ns"], trial["in"], trial["cached"], trial["out"])


def analyse(session: Session) -> Analysis:
    excluded = Counter(t["reason"] or "unknown" for t in session.trials if not t["valid"])
    valid = [t for t in session.trials if t["valid"]]
    loop = [t for t in valid if t["id"].startswith("loop-") and t.get("sdk_tps")]
    start = loop[0]["start_ns"] if loop else 0
    stop = loop[-1]["start_ns"] + loop[-1]["wall_ns"] if loop else 0
    return Analysis(
        baseline=_baseline(valid, (session.model or {}).get("tail_steps", 0)),
        sustained=[Point((t["start_ns"] - start) / 1e9, t["sdk_tps"]) for t in loop],
        headroom=[
            Point((s["at_ns"] - start) / 1e9, s["headroom"])
            for s in session.samples
            if loop and s.get("headroom") is not None and start <= s["at_ns"] <= stop
        ],
        retention=_retention(loop, start, stop),
        peak_memory=_peak_memory(session.samples),
        load_ms=session.model["load_ns"] / 1e6 if session.model else None,
        excluded=dict(excluded),
        missed_cooldowns=sum(1 for e in session.events if e["kind"] == "cooldown" and not e.get("met")),
    )


def _baseline(valid: list[dict], tail_steps: int) -> list[BaselineRow]:
    pairs: dict[str, list[dict]] = {}
    for trial in valid:
        if trial["pair"]:
            pairs.setdefault(trial["pair"], []).append(trial)
    groups: dict[str, list[tuple[PairResult, dict]]] = {}
    for name, trials in pairs.items():
        if len(trials) != 2:
            continue  # the other half was excluded and is already counted
        short, long = sorted(trials, key=lambda t: t["req_out"])
        groups.setdefault(name.rsplit("-", 1)[0], []).append((evaluate_pair(short, long, tail_steps), long))
    rows = []
    for label, items in groups.items():
        decode = spread(r.decode_tps for r, _ in items)
        assert decode is not None
        rows.append(
            BaselineRow(
                label=label,
                prompt_tokens=round(median(t["in"] for _, t in items)),
                pairs=len(items),
                decode=decode,
                prefill=spread(r.prefill_tps for r, _ in items),
                first_text_ms=spread(_ms(t.get("first_text_ns")) for _, t in items),
                paired=spread(r.paired_tps for r, _ in items),
            )
        )
    # Sorted by size, not by appearance: excluding a pair must not reshuffle the results.
    return sorted(rows, key=lambda row: row.prompt_tokens)


def _ms(ns: int | None) -> float | None:
    return None if ns is None else ns / 1e6


def _retention(loop: list[dict], start: int, stop: int) -> float | None:
    """Speed over the last two minutes as a share of the first two. None if the windows would touch."""
    if stop - start < 2 * WINDOW_NS:
        return None
    first = [t["sdk_tps"] for t in loop if t["start_ns"] < start + WINDOW_NS]
    last = [t["sdk_tps"] for t in loop if t["start_ns"] + t["wall_ns"] > stop - WINDOW_NS]
    return median(last) / median(first)


def _peak_memory(samples: list[dict]) -> Memory | None:
    known = [s for s in samples if s.get("rss_kb") is not None]
    if not known:
        return None
    peak = max(known, key=lambda s: s["rss_kb"])
    return Memory(peak["rss_kb"], peak.get("rss_file_kb"), peak.get("rss_private_kb"))
