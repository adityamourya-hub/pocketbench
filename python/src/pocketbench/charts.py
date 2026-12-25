"""Small inline SVG charts. No dependencies, so a report is one file that works offline."""

from __future__ import annotations

import json
import math
from collections.abc import Sequence
from html import escape

from pocketbench.stats import Point, Spread

WIDTH = 720


def ticks(top: float, count: int = 4) -> list[float]:
    """Round axis values from zero to at least ``top``."""
    if top <= 0:
        return [0.0, 1.0]
    raw = top / count
    magnitude = 10 ** math.floor(math.log10(raw))
    step = next(m * magnitude for m in (1, 2, 2.5, 5, 10) if m * magnitude >= raw * 0.999)
    return [i * step for i in range(math.ceil(top / step - 1e-9) + 1)]


def number(value: float) -> str:
    """Three significant digits or so, so that neighbouring figures line up."""
    if abs(value) >= 100:
        return f"{value:,.0f}"
    return f"{value:.1f}" if abs(value) >= 10 else f"{value:.2f}"


def tick_label(value: float) -> str:
    return f"{value:,.4f}".rstrip("0").rstrip(".")


def window(values: Sequence[float]) -> tuple[float, float]:
    """Axis limits for dots. They mark positions, so the axis need not start at zero, but it always
    spans at least a fifth of the value: otherwise ordinary noise would look dramatic."""
    low, high = min(values), max(values)
    middle = (low + high) / 2
    half = max((high - low) * 0.6, middle * 0.1)
    return max(0.0, middle - half), middle + half


def _between(low: float, high: float) -> list[float]:
    step = ticks(high - low)[1]
    first = math.ceil(low / step - 1e-9)
    return [i * step for i in range(first, math.floor(high / step + 1e-9) + 1)]


def _text(x: float, y: float, words: str, anchor: str = "start", cls: str = "q") -> str:
    return f'<text x="{x:.1f}" y="{y:.1f}" text-anchor="{anchor}" class="{cls}">{escape(words)}</text>'


def ranges(title: str, unit: str, rows: Sequence[tuple[str, Spread]]) -> str:
    """One row per group: every measurement as a dot, the range as a line, the median as a tick."""
    left, right, row_h, top = 150, 70, 44, 14
    low, high = window([v for _, s in rows for v in s.values])
    bottom = top + row_h * len(rows)

    def x(value: float) -> float:
        return left + (value - low) / (high - low) * (WIDTH - left - right)

    parts = []
    for tick in _between(low, high):
        parts.append(f'<line x1="{x(tick):.1f}" x2="{x(tick):.1f}" y1="{top}" y2="{bottom}" class="grid"/>')
        parts.append(_text(x(tick), bottom + 18, tick_label(tick), "middle"))
    for index, (label, values) in enumerate(rows):
        y = top + row_h * (index + 0.5)
        parts.append(_text(left - 14, y + 4, label, "end", "k"))
        parts.append(
            f'<line x1="{x(values.low):.1f}" x2="{x(values.high):.1f}" y1="{y}" y2="{y}" class="range"/>'
        )
        for value in values.values:
            parts.append(
                f'<circle cx="{x(value):.1f}" cy="{y}" r="4.5" class="dot">'
                f"<title>{number(value)} {escape(unit)}</title></circle>"
            )
        mid = x(values.median)
        parts.append(f'<line x1="{mid:.1f}" x2="{mid:.1f}" y1="{y - 11}" y2="{y + 11}" class="median"/>')
        parts.append(_text(x(values.high) + 14, y + 4, number(values.median), cls="v"))
    parts.append(_text(WIDTH - right, bottom + 36, unit, "end"))
    return _svg(title, bottom + 44, parts)


def line(
    title: str,
    unit: str,
    points: Sequence[Point],
    limit: tuple[float, str] | None = None,
    end: float | None = None,
) -> str:
    """One series over time, from a zero baseline, with an optional named reference line."""
    left, right, top, height = 52, 64, 16, 170
    bottom = top + height
    axis = ticks(max([p.value for p in points] + ([limit[0]] if limit else [])))
    end = max(end or points[-1].seconds, 1)
    minutes = [m for m in ticks(end / 60, 5) if m * 60 <= end * 1.02]

    def x(seconds: float) -> float:
        return left + seconds / end * (WIDTH - left - right)

    def y(value: float) -> float:
        return bottom - value / axis[-1] * height

    parts = []
    for tick in axis:
        parts.append(
            f'<line x1="{left}" x2="{WIDTH - right}" y1="{y(tick):.1f}" y2="{y(tick):.1f}" class="grid"/>'
        )
        parts.append(_text(left - 10, y(tick) + 4, tick_label(tick), "end"))
    for minute in minutes:
        parts.append(_text(x(minute * 60), bottom + 20, tick_label(minute), "middle"))
    parts.append(_text(WIDTH - right, bottom + 38, "minutes", "end"))
    if limit:
        at = y(limit[0])
        parts.append(f'<line x1="{left}" x2="{WIDTH - right}" y1="{at:.1f}" y2="{at:.1f}" class="limit"/>')
        parts.append(_text(left + 6, at - 6, limit[1]))
    path = "M" + "L".join(f"{x(p.seconds):.1f} {y(p.value):.1f}" for p in points)
    parts.append(f'<path d="{path}" class="line"/>')
    last = points[-1]
    parts.append(f'<circle cx="{x(last.seconds):.1f}" cy="{y(last.value):.1f}" r="4.5" class="dot"/>')
    parts.append(_text(x(last.seconds) + 10, y(last.value) + 4, number(last.value), cls="v"))
    parts.append(f'<line y1="{top}" y2="{bottom}" class="cross" visibility="hidden"/>')
    data = json.dumps(
        [[round(x(p.seconds), 1), f"{number(p.value)} {unit}", f"{p.seconds / 60:.1f} min"] for p in points]
    )
    return _svg(title, bottom + 46, parts, f' data-points="{escape(data)}" tabindex="0"')


def _svg(title: str, height: float, parts: list[str], extra: str = "") -> str:
    return (
        f'<div class="scroll"><svg viewBox="0 0 {WIDTH} {height:.0f}" role="img" aria-label="{escape(title)}"{extra}>'
        + "".join(parts)
        + "</svg></div>"
    )
